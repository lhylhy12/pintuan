package cn.bugstack.infrastructure.adapter.repository;

import cn.bugstack.infrastructure.dcc.DCCService;
import cn.bugstack.infrastructure.redis.IRedisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Resource;
import java.util.function.Supplier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description 仓储抽象类
 */
public abstract class AbstractRepository {

    private static final long DEFAULT_TTL_MS = TimeUnit.MINUTES.toMillis(10);
    private static final long NULL_TTL_MS = TimeUnit.SECONDS.toMillis(30);
    private static final String NULL_MARKER = "__GBM_CACHE_NULL_V2__";
    private static final String CACHE_PREFIX = "cache:v2:";

    private final Logger logger = LoggerFactory.getLogger(AbstractRepository.class);

    @Resource
    protected IRedisService redisService;
    
    @Resource
    protected DCCService dccService;

    /**
     * 通用缓存处理方法
     * 优先从缓存获取，缓存不存在则从数据库获取并写入缓存
     *
     * @param cacheKey      缓存键
     * @param dbFallback    数据库查询函数
     * @param <T>           返回类型
     * @return              查询结果
     */
    protected <T> T getFromCacheOrDb(String cacheKey, Supplier<T> dbFallback) {
        return getFromCacheOrDb(cacheKey, dbFallback, DEFAULT_TTL_MS);
    }

    /**
     * 通用缓存处理方法（带过期时间）
     * 优先从缓存获取，缓存不存在则从数据库获取并写入缓存
     *
     * @param cacheKey      缓存键
     * @param dbFallback    数据库查询函数
     * @param expired       正常值的基础过期时间（毫秒），额外增加0~10%的随机时间
     * @param <T>           返回类型
     * @return              查询结果
     */
    @SuppressWarnings("unchecked")
    protected <T> T getFromCacheOrDb(String cacheKey, Supplier<T> dbFallback, long expired) {
        if (expired <= 0) {
            throw new IllegalArgumentException("Cache TTL must be positive");
        }
        // 判断是否开启缓存
        if (dccService.isCacheOpenSwitch()) {
            // 从缓存获取
            // 使用版本键，避免旧版本永久缓存继续被读取。
            String versionedKey = CACHE_PREFIX + cacheKey;
            Object cacheResult = redisService.getValue(versionedKey);
            // 缓存存在则直接返回
            if (null != cacheResult) {
                return NULL_MARKER.equals(cacheResult) ? null : (T) cacheResult;
            }
            // 缓存不存在则从数据库获取
            T dbResult = dbFallback.get();
            // 空结果也短暂缓存，避免同一个不存在的ID反复查询数据库。
            if (null == dbResult) {
                redisService.setValue(versionedKey, NULL_MARKER, NULL_TTL_MS);
                return null;
            }
            // 写入缓存（带过期时间）
            long jitter = ThreadLocalRandom.current().nextLong(Math.max(1, expired / 10));
            redisService.setValue(versionedKey, dbResult, Math.addExact(expired, jitter));
            return dbResult;
        } else {
            // 缓存未开启，直接从数据库获取
            logger.warn("缓存降级 {}", cacheKey);
            return dbFallback.get();
        }
    }

}
