-- Update the original demo fixtures in place so their tickets and registrations keep the same IDs.
UPDATE activity AS activity
JOIN (
    SELECT 'ACT-ALGO-001' AS activity_code, '算法分享会：图论入门' AS title,
           'https://example.com/img/algo-talk.jpg' AS poster_url,
           '2026-10-10 12:00:00' AS registration_start, '2026-10-17 14:30:00' AS event_start,
           '2026-10-17 16:30:00' AS event_end, 0 AS status
    UNION ALL SELECT 'ACT-DEBATE-001', '新生辩论表演赛', 'https://example.com/img/debate.jpg',
           '2026-11-05 12:00:00', '2026-11-14 15:00:00', '2026-11-14 17:00:00', 0
    UNION ALL SELECT 'ACT-MUSIC-001', '草地音乐节', 'https://example.com/img/music.jpg',
           '2026-12-10 12:00:00', '2026-12-20 16:00:00', '2026-12-20 19:00:00', 1
    UNION ALL SELECT 'ACT-VOL-001', '校园开放日志愿者', 'https://example.com/img/volunteer.jpg',
           '2026-12-12 09:00:00', '2027-01-10 09:00:00', '2027-01-10 12:00:00', 1
) AS fixture ON activity.activity_code = fixture.activity_code
    AND activity.title = fixture.title AND activity.poster_url = fixture.poster_url
SET activity.registration_start = fixture.registration_start, activity.event_start = fixture.event_start,
    activity.event_end = fixture.event_end, activity.status = fixture.status
WHERE activity.status = 1
  AND activity.event_start = DATE_ADD(activity.registration_start, INTERVAL 1 DAY)
  AND activity.event_end = DATE_ADD(activity.event_start, INTERVAL 1 DAY);

-- Match only the old hard-coded smoke fixtures, retaining the code used by the recovery script.
UPDATE activity AS activity
JOIN (
    SELECT 0 AS slot, '冬日手作体验课' AS title, '手工社' AS club_name, '艺术楼 204' AS venue,
           '制作纸雕书签，材料由社团提供。' AS description,
           '2026-12-20 10:00:00' AS registration_start, '2027-01-09 14:30:00' AS event_start,
           '2027-01-09 16:00:00' AS event_end
    UNION ALL SELECT 1, '图书馆文献检索入门', '读书协会', '图书馆研讨室 2',
           '通过资料查找练习熟悉图书馆数据库。',
           '2026-12-21 12:00:00', '2027-01-16 15:00:00', '2027-01-16 16:30:00'
) AS fixture ON MOD(activity.id, 2) = fixture.slot
SET activity.title = fixture.title, activity.club_name = fixture.club_name, activity.activity_type = '工作坊',
    activity.venue = fixture.venue, activity.description = fixture.description,
    activity.registration_start = fixture.registration_start, activity.event_start = fixture.event_start,
    activity.event_end = fixture.event_end
WHERE activity.activity_code REGEXP '^SMOKE-[a-f0-9]{10}$'
  AND activity.title = CONCAT('Cloud smoke ', SUBSTRING(activity.activity_code, 7))
  AND activity.club_name = 'Test' AND activity.activity_type = 'Lecture' AND activity.venue = 'Room'
  AND activity.registration_start = '2030-01-01 09:00:00' AND activity.event_start = '2030-01-02 09:00:00';

UPDATE activity
SET title = '校园摄影入门体验课', club_name = '摄影协会', activity_type = '工作坊', venue = '学生活动中心 305',
    description = '从构图和光线入门，课后在校园内完成一组照片。',
    registration_start = '2026-09-12 09:00:00', event_start = '2026-09-19 15:00:00',
    event_end = '2026-09-19 17:00:00', status = 0
WHERE activity_code = 'LOAD-TEST' AND title = 'Load test'
  AND club_name = 'Test' AND activity_type = 'Test' AND venue = 'Room';
