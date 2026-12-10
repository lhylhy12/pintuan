package cn.bugstack.domain.trade.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description 用户实体对象
 * @create 2025-01-11 09:21
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserEntity {

    private String userId;

}
/*
用户准备下单
UserEntity
PayActivityEntity
PayDiscountEntity
       ↓
锁单责任链
TradeLockRuleCommandEntity
TradeLockRuleFilterBackEntity
       ↓
创建营销订单
MarketPayOrderEntity
       ↓
用户支付成功
TradePaySuccessEntity
       ↓
结算责任链
TradeSettlementRuleCommandEntity
TradeSettlementRuleFilterBackEntity
       ↓
结算完成
TradePaySettlementEntity
NotifyTaskEntity
       ↓
如果用户退款
TradeRefundCommandEntity
TradeRefundOrderEntity
TradeRefundBehaviorEntity
 */
