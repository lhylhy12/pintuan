package cn.bugstack.test.regression;

import cn.bugstack.infrastructure.adapter.repository.AbstractRepository;
import cn.bugstack.infrastructure.dao.ICrowdTagsDetailDao;
import cn.bugstack.infrastructure.dcc.DCCService;
import cn.bugstack.infrastructure.redis.CrowdTagCache;
import cn.bugstack.infrastructure.redis.IRedisService;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class CacheAndTagRegressionTest {
    private static class Repository extends AbstractRepository {
        <T> T query(Supplier<T> fallback) { return getFromCacheOrDb("test", fallback); }
    }

    @Test
    public void cacheHitAndNullHitSkipDatabaseAndBothHaveTtl() {
        IRedisService redis = mock(IRedisService.class);
        DCCService dcc = mock(DCCService.class);
        when(dcc.isCacheOpenSwitch()).thenReturn(true);
        Map<String, Object> cache = new HashMap<>();
        when(redis.getValue(anyString())).thenAnswer(call -> cache.get(call.getArgument(0)));
        doAnswer(call -> { cache.put(call.getArgument(0), call.getArgument(1)); return null; })
                .when(redis).setValue(anyString(), any(), anyLong());
        Repository repository = new Repository();
        ReflectionTestUtils.setField(repository, "redisService", redis);
        ReflectionTestUtils.setField(repository, "dccService", dcc);
        AtomicInteger calls = new AtomicInteger();
        Supplier<String> query = () -> { calls.incrementAndGet(); return "value"; };
        assertEquals("value", repository.query(query));
        assertEquals("value", repository.query(query));
        assertEquals(1, calls.get());
        ArgumentCaptor<Long> ttl = ArgumentCaptor.forClass(Long.class);
        verify(redis).setValue(eq("cache:v2:test"), eq("value"), ttl.capture());
        assertTrue(ttl.getValue() >= 600000 && ttl.getValue() < 660000);

        cache.clear();
        Supplier<String> missing = () -> { calls.incrementAndGet(); return null; };
        assertNull(repository.query(missing));
        assertNull(repository.query(missing));
        assertEquals(2, calls.get());
        verify(redis).setValue(eq("cache:v2:test"), anyString(), eq(30000L));
        // DCC关闭缓存后，即使已有空值占位，也必须访问数据库且不回写。
        clearInvocations(redis);
        when(dcc.isCacheOpenSwitch()).thenReturn(false);
        assertEquals("value", repository.query(query));
        assertEquals(3, calls.get());
        verifyNoInteractions(redis);
    }

    @Test
    public void tagCacheMissChecksDatabaseAndMigratesOnlyActualMembers() {
        IRedisService redis = mock(IRedisService.class);
        ICrowdTagsDetailDao dao = mock(ICrowdTagsDetailDao.class);
        CrowdTagCache tags = new CrowdTagCache();
        ReflectionTestUtils.setField(tags, "redisService", redis);
        ReflectionTestUtils.setField(tags, "crowdTagsDetailDao", dao);
        assertFalse(tags.contains("vip", "outsider"));
        verify(redis, never()).addToSet(anyString(), anyString());
        when(dao.countMember(any())).thenReturn(1);
        assertTrue(tags.contains("vip", "member"));
        verify(redis).addToSet(CrowdTagCache.key("vip"), "member");
        when(redis.isSetMember(CrowdTagCache.key("vip"), "member")).thenReturn(true);
        clearInvocations(dao);
        assertTrue(tags.contains("vip", "member"));
        assertTrue(tags.contains(null, "member"));
        verifyNoInteractions(dao);
    }
}
