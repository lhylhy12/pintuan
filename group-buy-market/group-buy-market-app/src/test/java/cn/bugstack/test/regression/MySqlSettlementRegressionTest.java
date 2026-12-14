package cn.bugstack.test.regression;

import cn.bugstack.infrastructure.adapter.repository.TradeRepository;
import cn.bugstack.infrastructure.dao.*;
import org.junit.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 显式启用 -Dregression.mysql=true；仅创建/删除随机命名的独立测试库。 */
public class MySqlSettlementRegressionTest {
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String database;
    private TransactionTemplate tx;
    private IGroupBuyOrderDao teams;
    private IGroupBuyOrderListDao orders;
    private INotifyTaskDao tasks;

    @Before
    public void setup() throws Exception {
        Assume.assumeTrue(Boolean.getBoolean("regression.mysql"));
        String user = System.getenv().getOrDefault("GBM_TEST_MYSQL_USER", "root");
        String password = System.getenv().getOrDefault("GBM_TEST_MYSQL_PASSWORD", "");
        String server = System.getProperty("regression.mysql.server", "127.0.0.1:3306");
        String options = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
        admin = new JdbcTemplate(new DriverManagerDataSource("jdbc:mysql://" + server + "/" + options, user, password));
        database = "gbm_regression_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create database " + database);
        DriverManagerDataSource dataSource = new DriverManagerDataSource("jdbc:mysql://" + server + "/" + database + options, user, password);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("create table group_buy_order (id bigint primary key auto_increment, team_id varchar(32) unique, "
                + "activity_id bigint, target_count int, complete_count int, lock_count int, status int, update_time datetime) engine=InnoDB");
        jdbc.execute("create table group_buy_order_list (id bigint primary key auto_increment, user_id varchar(32), "
                + "team_id varchar(32), out_trade_no varchar(32) unique, status int, out_trade_time datetime, update_time datetime) engine=InnoDB");
        jdbc.execute("create table notify_task (id bigint primary key auto_increment, activity_id bigint, team_id varchar(32), "
                + "notify_category varchar(32), notify_type varchar(32), notify_mq varchar(128), notify_url varchar(255), "
                + "notify_count int, notify_status int, parameter_json text, uuid varchar(255) unique, create_time datetime, update_time datetime) engine=InnoDB");
        SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setMapperLocations(new ClassPathResource("mybatis/mapper/group_buy_order_mapper.xml"),
                new ClassPathResource("mybatis/mapper/group_buy_order_list_mapper.xml"),
                new ClassPathResource("mybatis/mapper/nofify_task_mapper.xml"));
        SqlSessionTemplate session = new SqlSessionTemplate(factory.getObject());
        teams = session.getMapper(IGroupBuyOrderDao.class);
        orders = session.getMapper(IGroupBuyOrderListDao.class);
        tasks = session.getMapper(INotifyTaskDao.class);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        seed();
    }

    @After
    public void cleanup() {
        if (admin != null && database != null && database.matches("gbm_regression_[0-9a-f]{32}")) {
            admin.execute("drop database if exists " + database);
        }
    }

    @Test
    public void concurrentLastPaymentsCreateExactlyOneTaskAndDuplicatesDoNotIncrement() throws Exception {
        TradeRepository repository = TradeRepositoryRegressionTest.repository(teams, orders, tasks);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (String trade : Arrays.asList("b", "c")) {
                results.add(pool.submit(() -> {
                    start.await();
                    tx.execute(status -> repository.settlementMarketPayOrder(TradeRepositoryRegressionTest.aggregate(trade)));
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> result : results) result.get(15, TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        assertEquals(Integer.valueOf(3), jdbc.queryForObject("select complete_count from group_buy_order", Integer.class));
        assertEquals(Integer.valueOf(1), jdbc.queryForObject("select status from group_buy_order", Integer.class));
        assertEquals(Integer.valueOf(1), jdbc.queryForObject("select count(*) from notify_task", Integer.class));
        String payload = jdbc.queryForObject("select parameter_json from notify_task", String.class);
        assertTrue(payload.contains("a") && payload.contains("b") && payload.contains("c"));
        tx.execute(status -> repository.settlementMarketPayOrder(TradeRepositoryRegressionTest.aggregate("c")));
        assertEquals(Integer.valueOf(3), jdbc.queryForObject("select complete_count from group_buy_order", Integer.class));
        assertEquals(Integer.valueOf(1), jdbc.queryForObject("select count(*) from notify_task", Integer.class));
    }

    @Test
    public void taskInsertFailureRollsBackOrderAndTeamUpdates() {
        jdbc.update("update group_buy_order set complete_count=2");
        jdbc.update("update group_buy_order_list set status=1 where out_trade_no='b'");
        INotifyTaskDao brokenTasks = mock(INotifyTaskDao.class);
        doThrow(new IllegalStateException("simulated task insert failure")).when(brokenTasks).insert(any());
        TradeRepository repository = TradeRepositoryRegressionTest.repository(teams, orders, brokenTasks);
        try {
            tx.execute(status -> repository.settlementMarketPayOrder(TradeRepositoryRegressionTest.aggregate("c")));
            fail("Expected insert failure");
        } catch (IllegalStateException expected) { /* simulated DB error */ }
        assertEquals(Integer.valueOf(2), jdbc.queryForObject("select complete_count from group_buy_order", Integer.class));
        assertEquals(Integer.valueOf(0), jdbc.queryForObject("select status from group_buy_order", Integer.class));
        assertEquals(Integer.valueOf(0), jdbc.queryForObject("select status from group_buy_order_list where out_trade_no='c'", Integer.class));
        assertEquals(Integer.valueOf(0), jdbc.queryForObject("select count(*) from notify_task", Integer.class));
    }

    private void seed() {
        jdbc.update("insert into group_buy_order(team_id,activity_id,target_count,complete_count,lock_count,status) values('team',1,3,1,3,0)");
        jdbc.update("insert into group_buy_order_list(user_id,team_id,out_trade_no,status) values('a','team','a',1),('b','team','b',0),('c','team','c',0)");
    }
}
