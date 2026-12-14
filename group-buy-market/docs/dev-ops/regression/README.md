# 拼团一致性与缓存改造

## 行为变更

- 结算在数据库事务内先锁团行，再更新个人订单与支付人数；成团状态用 `complete_count = target_count and status = 0` 条件更新决定。只有完成状态流转的事务创建通知任务。重复已完成支付回调不再次增加人数。退单也采用先团后明细的锁顺序。
- Redis名额校验/预占/TTL设置放入Lua；取消每序号SETNX标记。预占、恢复计数使用同一个Cluster hash tag。计数不存在时从数据库 `lock_count` 初始化，不能从零重发名额。计数TTL为活动有效分钟数加60分钟，在成功预占时同步续期。
- 退单恢复的幂等标记与恢复计数递增由一个Lua完成，标记保留30天；已过期的计数不会由恢复消息重新创建。数据库写入失败使用独立补偿标记。Lua只保证Redis内部原子性，不能代替跨Redis/MySQL的一致性事务。
- 修复已成团退单即时通知漏传uuid；补偿任务默认每分钟扫描一次，可用 `group-buy.notify.cron` 覆盖。回调任务使用不显式指定租期的 `tryLock(waitTime, unit)`，由Redisson看门狗续租。普通发送异常不会错误地将线程标记为中断。
- 人群标签改用Redis Set原始用户ID。写入DB后更新Set；Set未命中时按DB的 `(tag_id,user_id)` 明细精确判断，并把真实成员懒迁移到新Set。未配置tagId表示无限制，已配置但无明细的标签不再默认放行。非成员查询目前会回源，不宣称已实现数仓采集或完整画像。
- 普通缓存默认TTL为10分钟加0~10%的随机时间；空值占位30秒；显式传入的TTL单位仍为毫秒。DCC关闭缓存时不读、不回写Redis。本次未增加热点回源锁，也未增加Redis异常自动回源。

## Redis版本键与部署

- 名额：`group_buy_market:stock:v2:{activityId_teamId}:occupied`，恢复量追加 `:recovery`。
- 标签：`group_buy_market:tag:members:v2:tagId`。
- 活动/折扣缓存：旧业务缓存键前增加 `cache:v2:`。未来后台更库删缓存必须删除这个实际版本键。
- 新版本不读取旧位图和旧永久缓存，旧键不会自动删除；先确认没有旧实例使用，再单独规划清理。不要使用FLUSHDB或批量删除未知键。
- 升级应停止旧实例处理锁单/退单后整体切换，避免新旧名额计数同时工作。已落库的订单继续有效，新计数按DB基线初始化，历史标签成员按查询迁移。
- Redis丢失/过期重建与延迟退款消息之间仍可能产生短暂计数偏差；MySQL `lock_count < target_count` 保留最终人数约束。进程在Redis预占成功后、DB写入前崩溃仍需对账或预占超时回收设计，本次不宣称全链路恰好一次。
- HTTP/MQ通知仍属于可重试的至少一次发送，接收方必须保证业务幂等；本次未改造MQ publisher confirm或业务退款支付网关。

## 回归测试

新测试位于 `group-buy-market-app/src/test/java/cn/bugstack/test/regression/`。默认构建仍跳过原有依赖业务环境的联调测试；使用 `-DskipTests=false` 显式执行选定测试。

仅运行单元测试：

```powershell
mvn -pl group-buy-market-app -am test -DskipTests=false '-Dtest=CacheAndTagRegressionTest,TradeRepositoryRegressionTest' -DfailIfNoTests=false
```

真实Redis/MySQL测试请使用独立测试实例，例如Redis 56379、MySQL 56306；不要指向业务库。MySQL测试会创建并删除 `gbm_regression_<随机UUID>` 专属库。Redis测试只使用 `gbm-regression:{随机UUID}` 前缀，结束后清理自己的键。

```powershell
$env:GBM_TEST_MYSQL_USER = 'root'
$env:GBM_TEST_MYSQL_PASSWORD = '<独立测试实例密码>'
mvn -pl group-buy-market-app -am test -DskipTests=false '-Dtest=CacheAndTagRegressionTest,TradeRepositoryRegressionTest,RedisStockRegressionTest,MySqlSettlementRegressionTest' -DfailIfNoTests=false '-Dregression.redis.address=redis://127.0.0.1:56379' '-Dregression.mysql=true' '-Dregression.mysql.server=127.0.0.1:56306'
```

覆盖：正常值/空值缓存命中、TTL范围、DCC绕过缓存、旧标签懒迁移与非成员拒绝、旧人数快照结算、重复支付幂等、退单任务uuid、100次并发预占与50次重复退款、计数重建、数据库最后两人并发结算仅创建一条任务、通知任务落库失败事务回滚。
