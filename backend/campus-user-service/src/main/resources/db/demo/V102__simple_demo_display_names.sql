-- Update the fixture names while preserving usernames, credentials and linked records.
UPDATE `user` AS account
JOIN (
    SELECT 'demo_student' AS username, 'student@campusclub.test' AS email,
           '林小满' AS previous_name, '小明' AS display_name
    UNION ALL SELECT 'demo_student2', 'student2@campusclub.test', '周一诺', '小林'
    UNION ALL SELECT 'demo_student3', 'student3@campusclub.test', '沈乐', '小雨'
    UNION ALL SELECT 'demo_helper', 'helper@campusclub.test', '许知远', '小周'
    UNION ALL SELECT 'demo_admin', 'admin@campusclub.test', '陈予安', '小陈'
) AS fixture ON account.username = fixture.username
    AND account.email = fixture.email
    AND account.real_name = fixture.previous_name
SET account.real_name = fixture.display_name;
