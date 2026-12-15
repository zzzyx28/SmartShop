INSERT INTO activity(activity_code,title,club_name,activity_type,venue,description,
                     registration_start,event_start,event_end,status)
VALUES
 ('ACT-WINTER-EXPO-001','冬日社团成果展','学生社团联合会','文艺','大学生活动中心一层','展出本学期各社团的作品，展期内可现场参观。',
  '2026-12-01 12:00:00','2026-12-12 09:00:00','2026-12-20 18:00:00',1),
 ('ACT-RADIO-TOUR-001','校园广播台导览','校园广播台','参访','校园广播台演播室','参观演播室，了解一档校园广播从选题到播出的流程。',
  '2026-12-13 12:00:00','2027-01-23 14:00:00','2027-01-23 15:30:00',1),
 ('ACT-PODCAST-001','播客录音间体验','校园广播台','工作坊','融媒体中心录音间','一个时段接待一组同学，可带一位同伴一起录制。',
  '2026-12-13 12:00:00','2027-01-24 15:00:00','2027-01-24 16:30:00',1),
 ('ACT-FILM-LAB-001','胶片冲洗工作坊','摄影协会','工作坊','艺术楼暗房','观摩可旁听冲洗流程，实操台可亲手完成一卷胶片冲洗。',
  '2026-12-13 12:00:00','2027-01-30 14:00:00','2027-01-30 16:30:00',1),
 ('ACT-SPRING-FAIR-001','春季社团体验日','学生社团联合会','招新','银杏广场','各社团开放体验摊位，可以与负责人交流并预约后续活动。',
  '2027-02-20 12:00:00','2027-03-06 10:00:00','2027-03-06 16:00:00',1),
 ('ACT-CAMPUS-MARKET-001','春日公益市集摊主说明会','志愿者协会','志愿','学生活动中心 204','本轮摊主征集已截止，说明会面向已报名的摊主。',
  '2026-12-01 12:00:00','2027-04-10 14:00:00','2027-04-10 15:30:00',0)
ON DUPLICATE KEY UPDATE activity_code = activity.activity_code;

INSERT INTO ticket_tier(activity_id,ticket_code,tier_name,price,capacity,is_default)
SELECT activity.id, tier.ticket_code, tier.tier_name, 0, tier.capacity, tier.is_default
FROM activity
JOIN (
    SELECT 'ACT-WINTER-EXPO-001' AS activity_code, 'TCK-WINTER-EXPO-001' AS ticket_code,
           '观展预约' AS tier_name, 30 AS capacity, 1 AS is_default
    UNION ALL SELECT 'ACT-RADIO-TOUR-001','TCK-RADIO-TOUR-001','导览票',18,1
    UNION ALL SELECT 'ACT-PODCAST-001','TCK-PODCAST-001','录音间预约',0,1
    UNION ALL SELECT 'ACT-FILM-LAB-001','TCK-FILM-OBS-001','观摩席',12,1
    UNION ALL SELECT 'ACT-FILM-LAB-001','TCK-FILM-HANDS-001','实操台',0,0
    UNION ALL SELECT 'ACT-SPRING-FAIR-001','TCK-SPRING-FAIR-001','入场预约',60,1
    UNION ALL SELECT 'ACT-CAMPUS-MARKET-001','TCK-CAMPUS-MARKET-001','摊主席',6,1
) AS tier ON activity.activity_code = tier.activity_code
WHERE NOT EXISTS (SELECT 1 FROM ticket_tier AS existing WHERE existing.ticket_code = tier.ticket_code);

-- Each sold-out tier starts with one occupied slot, so cancellation can free a real seat.
INSERT INTO registration(user_id,activity_id,ticket_tier_id,ticket_count,unit_price,total_price,status,created_at)
SELECT participant.user_id, tier.activity_id, tier.id, 1, tier.price, tier.price, 1, '2026-12-13 12:30:00'
FROM ticket_tier AS tier
JOIN (
    SELECT 'TCK-PODCAST-001' AS ticket_code, 1 AS user_id  -- 小明
    UNION ALL SELECT 'TCK-FILM-HANDS-001', 5              -- 小雨
) AS participant ON tier.ticket_code = participant.ticket_code
WHERE NOT EXISTS (SELECT 1 FROM registration AS existing
                  WHERE existing.activity_id = tier.activity_id AND existing.user_id = participant.user_id);
