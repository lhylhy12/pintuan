package cn.bugstack.test.regression;

import cn.bugstack.domain.trade.model.aggregate.*;
import cn.bugstack.domain.trade.model.entity.*;
import cn.bugstack.domain.trade.model.valobj.*;
import cn.bugstack.infrastructure.adapter.repository.TradeRepository;
import cn.bugstack.infrastructure.dao.*;
import cn.bugstack.infrastructure.dao.po.*;
import cn.bugstack.types.enums.GroupBuyOrderEnumVO;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.Arrays;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class TradeRepositoryRegressionTest {
    @Test
    public void staleTeamSnapshotStillCreatesTaskWhenDatabaseReachesTarget() {
        IGroupBuyOrderDao teams = mock(IGroupBuyOrderDao.class);
        IGroupBuyOrderListDao orders = mock(IGroupBuyOrderListDao.class);
        INotifyTaskDao tasks = mock(INotifyTaskDao.class);
        TradeRepository repository = repository(teams, orders, tasks);
        when(teams.queryGroupBuyTeamForUpdate("team")).thenReturn(GroupBuyOrder.builder().teamId("team").build());
        when(orders.updateOrderStatus2COMPLETE(any())).thenReturn(1);
        when(teams.updateAddCompleteCount("team")).thenReturn(1);
        when(teams.updateOrderStatus2COMPLETE("team")).thenReturn(1);
        when(orders.queryGroupBuyCompleteOrderOutTradeNoListByTeamId("team"))
                .thenReturn(Arrays.asList("a", "b", "c"));
        NotifyTaskEntity task = repository.settlementMarketPayOrder(aggregate("c"));
        assertNotNull(task);
        assertNotNull(task.getUuid());
        verify(tasks).insert(any());
        // 完全相同的支付回调再次到达：不增加人数、不产生新任务。
        when(orders.updateOrderStatus2COMPLETE(any())).thenReturn(0);
        when(orders.queryOrderForSettlement(any())).thenReturn(GroupBuyOrderList.builder().status(1).build());
        assertNull(repository.settlementMarketPayOrder(aggregate("c")));
        verify(teams, times(1)).updateAddCompleteCount("team");
        verify(tasks, times(1)).insert(any());
    }

    @Test
    public void notYetFormedDoesNotThrowOrCreateTask() {
        IGroupBuyOrderDao teams = mock(IGroupBuyOrderDao.class);
        IGroupBuyOrderListDao orders = mock(IGroupBuyOrderListDao.class);
        INotifyTaskDao tasks = mock(INotifyTaskDao.class);
        TradeRepository repository = repository(teams, orders, tasks);
        when(teams.queryGroupBuyTeamForUpdate("team")).thenReturn(new GroupBuyOrder());
        when(orders.updateOrderStatus2COMPLETE(any())).thenReturn(1);
        when(teams.updateAddCompleteCount("team")).thenReturn(1);
        assertNull(repository.settlementMarketPayOrder(aggregate("b")));
        verifyNoInteractions(tasks);
    }

    @Test
    public void formedTeamRefundPreservesTaskUuidForImmediateNotification() {
        IGroupBuyOrderDao teams = mock(IGroupBuyOrderDao.class);
        IGroupBuyOrderListDao orders = mock(IGroupBuyOrderListDao.class);
        INotifyTaskDao tasks = mock(INotifyTaskDao.class);
        TradeRepository repository = repository(teams, orders, tasks);
        when(orders.paidTeam2Refund(any())).thenReturn(1);
        when(teams.queryGroupBuyTeamForUpdate("team")).thenReturn(new GroupBuyOrder());
        when(teams.paidTeam2Refund(any())).thenReturn(1);
        TradeRefundOrderEntity order = TradeRefundOrderEntity.builder().teamId("team").orderId("order")
                .userId("user").outTradeNo("external").activityId(1L).build();
        NotifyTaskEntity result = repository.paidTeam2Refund(GroupBuyRefundAggregate
                .buildPaidTeam2RefundAggregate(order, -1, -1, GroupBuyOrderEnumVO.COMPLETE_FAIL));
        ArgumentCaptor<NotifyTask> saved = ArgumentCaptor.forClass(NotifyTask.class);
        verify(tasks).insert(saved.capture());
        assertNotNull(result.getUuid());
        assertEquals(saved.getValue().getUuid(), result.getUuid());
    }

    static TradeRepository repository(IGroupBuyOrderDao teams, IGroupBuyOrderListDao orders, INotifyTaskDao tasks) {
        TradeRepository repository = new TradeRepository();
        ReflectionTestUtils.setField(repository, "groupBuyOrderDao", teams);
        ReflectionTestUtils.setField(repository, "groupBuyOrderListDao", orders);
        ReflectionTestUtils.setField(repository, "notifyTaskDao", tasks);
        return repository;
    }

    static GroupBuyTeamSettlementAggregate aggregate(String tradeNo) {
        return GroupBuyTeamSettlementAggregate.builder()
                .userEntity(UserEntity.builder().userId(tradeNo).build())
                .groupBuyTeamEntity(GroupBuyTeamEntity.builder().teamId("team").activityId(1L)
                        .targetCount(3).completeCount(1) // 故意传入并发请求共同读取的旧快照
                        .notifyConfigVO(NotifyConfigVO.builder().notifyType(NotifyTypeEnumVO.MQ)
                                .notifyMQ("topic.team_success").build()).build())
                .tradePaySuccessEntity(TradePaySuccessEntity.builder().outTradeNo(tradeNo)
                        .outTradeTime(new java.util.Date()).build()).build();
    }
}
