package cn.bugstack.infrastructure.redis;

import cn.bugstack.infrastructure.dao.ICrowdTagsDetailDao;
import cn.bugstack.infrastructure.dao.po.CrowdTagsDetail;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/** 精确用户集合；未命中时查DB并懒迁移，绝不因新版本Key不存在而放行。 */
@Component
public class CrowdTagCache {
    @Resource
    private IRedisService redisService;
    @Resource
    private ICrowdTagsDetailDao crowdTagsDetailDao;

    public static String key(String tagId) {
        return "group_buy_market:tag:members:v2:" + tagId;
    }

    public void add(String tagId, String userId) {
        redisService.addToSet(key(tagId), userId);
    }

    public boolean contains(String tagId, String userId) {
        if (StringUtils.isBlank(tagId)) return true; // 未配置人群限制
        if (StringUtils.isBlank(userId)) return false;
        if (redisService.isSetMember(key(tagId), userId)) return true;
        CrowdTagsDetail request = new CrowdTagsDetail();
        request.setTagId(tagId);
        request.setUserId(userId);
        if (crowdTagsDetailDao.countMember(request) == 0) return false;
        add(tagId, userId);
        return true;
    }
}
