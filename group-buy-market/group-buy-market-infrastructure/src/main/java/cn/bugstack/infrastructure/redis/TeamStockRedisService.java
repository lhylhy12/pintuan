package cn.bugstack.infrastructure.redis;

import cn.bugstack.infrastructure.dao.IGroupBuyOrderDao;
import cn.bugstack.infrastructure.dao.po.GroupBuyOrder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import javax.annotation.Resource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Redis原子预占与补偿；MySQL条件更新仍是最终人数约束。 */
@Component
public class TeamStockRedisService {

    static final String OCCUPY = loadScript("redis/occupy-team-stock.lua");
    static final String RECOVER = loadScript("redis/recover-team-stock.lua");

    @Resource
    private IRedisService redisService;
    @Resource
    private IGroupBuyOrderDao groupBuyOrderDao;

    public boolean occupy(String teamId, String stockKey, String recoveryKey, int target, int validTime) {
        long ttl = TimeUnit.MINUTES.toMillis(Math.max(1L, validTime) + 60L);
        long result = redisService.evalLong(OCCUPY, Arrays.asList(stockKey, recoveryKey), target, ttl, -1);
        if (result == -1) {
            GroupBuyOrder team = groupBuyOrderDao.queryGroupBuyTeamByTeamId(teamId);
            if (team == null) return false;
            // 冷启动/过期后从数据库已锁人数恢复，不能从零重新发放名额。
            result = redisService.evalLong(OCCUPY, Arrays.asList(stockKey, recoveryKey),
                    target, ttl, team.getLockCount());
        }
        return result == 1;
    }

    public void recoverFailure(String recoveryKey, int validTime) {
        if (recoveryKey == null || recoveryKey.isEmpty()) return;
        recover(recoveryKey, "failure:" + UUID.randomUUID(),
                TimeUnit.MINUTES.toMillis(Math.max(1L, validTime) + 60L));
    }

    public void recoverRefund(String recoveryKey, String orderId) {
        if (recoveryKey == null || recoveryKey.isEmpty() || orderId == null || orderId.isEmpty()) return;
        recover(recoveryKey, "refund:" + orderId, TimeUnit.DAYS.toMillis(30));
    }

    private void recover(String recoveryKey, String operation, long markerTtl) {
        String suffix = ":recovery";
        if (!recoveryKey.endsWith(suffix)) throw new IllegalArgumentException("Unsupported stock key");
        String stockKey = recoveryKey.substring(0, recoveryKey.length() - suffix.length());
        redisService.evalLong(RECOVER, Arrays.asList(stockKey, recoveryKey, stockKey + ":" + operation), markerTtl);
    }

    private static String loadScript(String path) {
        try (InputStream input = new ClassPathResource(path).getInputStream()) {
            return StreamUtils.copyToString(input, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
