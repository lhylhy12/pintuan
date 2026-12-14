package cn.bugstack.test.regression;

import cn.bugstack.infrastructure.dao.IGroupBuyOrderDao;
import cn.bugstack.infrastructure.dao.po.GroupBuyOrder;
import cn.bugstack.infrastructure.redis.RedissonService;
import cn.bugstack.infrastructure.redis.TeamStockRedisService;
import org.junit.*;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** -Dregression.redis.address=redis://127.0.0.1:56379，测试仅使用随机前缀Key。 */
public class RedisStockRegressionTest {
    private RedissonClient client;
    private TeamStockRedisService stock;
    private String key;
    private String recovery;
    private IGroupBuyOrderDao dao;

    @Before
    public void setup() {
        String address = System.getProperty("regression.redis.address");
        Assume.assumeNotNull(address);
        Config config = new Config();
        config.useSingleServer().setAddress(address).setConnectionMinimumIdleSize(1).setConnectionPoolSize(8);
        client = Redisson.create(config);
        RedissonService redis = new RedissonService();
        ReflectionTestUtils.setField(redis, "redissonClient", client);
        stock = new TeamStockRedisService();
        dao = mock(IGroupBuyOrderDao.class);
        when(dao.queryGroupBuyTeamByTeamId("team"))
                .thenReturn(GroupBuyOrder.builder().teamId("team").lockCount(1).build());
        ReflectionTestUtils.setField(stock, "redisService", redis);
        ReflectionTestUtils.setField(stock, "groupBuyOrderDao", dao);
        key = "gbm-regression:{" + UUID.randomUUID() + "}:occupied";
        recovery = key + ":recovery";
    }

    @After
    public void cleanup() {
        if (client != null) {
            client.getKeys().deleteByPattern(key + "*");
            client.shutdown();
        }
    }

    @Test
    public void concurrentReservationsNeverExceedRemainingCapacityAndRecoveryIsIdempotent() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Callable<Boolean>> attempts = new ArrayList<>();
            for (int i = 0; i < 100; i++) attempts.add(() -> stock.occupy("team", key, recovery, 3, 15));
            int accepted = 0;
            for (Future<Boolean> result : pool.invokeAll(attempts)) if (result.get()) accepted++;
            assertEquals(2, accepted);
            assertEquals(3, client.getAtomicLong(key).get());
            assertTrue(client.getAtomicLong(key).remainTimeToLive() > 0);
            assertTrue(client.getAtomicLong(recovery).remainTimeToLive() > 0);
            List<Callable<Void>> refunds = new ArrayList<>();
            for (int i = 0; i < 50; i++) refunds.add(() -> { stock.recoverRefund(recovery, "order"); return null; });
            for (Future<Void> result : pool.invokeAll(refunds)) result.get();
            assertEquals(1, client.getAtomicLong(recovery).get());
            long ttl = client.getBucket(key + ":refund:order").remainTimeToLive();
            assertTrue(ttl > TimeUnit.DAYS.toMillis(29) && ttl <= TimeUnit.DAYS.toMillis(30));
            assertTrue(stock.occupy("team", key, recovery, 3, 15));
            assertFalse(stock.occupy("team", key, recovery, 3, 15));
        } finally { pool.shutdownNow(); }
    }

    @Test
    public void failedWriteCanRecoverAndExpiredCountersReloadDatabaseInsteadOfZero() {
        assertTrue(stock.occupy("team", key, recovery, 2, 15));
        stock.recoverFailure(recovery, 15);
        assertTrue(stock.occupy("team", key, recovery, 2, 15));
        client.getKeys().delete(key, recovery);
        when(dao.queryGroupBuyTeamByTeamId("team"))
                .thenReturn(GroupBuyOrder.builder().lockCount(2).build());
        assertFalse(stock.occupy("team", key, recovery, 2, 15));
        client.getKeys().delete(key, recovery);
        stock.recoverRefund(recovery, "expired-order");
        assertFalse(client.getAtomicLong(recovery).isExists());
    }
}
