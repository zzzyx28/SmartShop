-- Rename the original demo fixtures in place so Ticket and AI keep their user IDs.
-- Match the original student/employee number and role, and leave occupied usernames alone.
UPDATE `user` AS account
JOIN (
    SELECT 'alice123' AS old_username, '2021001001' AS old_id_card, 1 AS user_type,
           'demo_student' AS username, '林小满' AS real_name, 'student@campusclub.test' AS email,
           '$2y$10$9eM0QD4Cl6cUpLY/BQr42ewVLUCRyoT5VWKd2tuFQN0rGuhhPcPoa' AS password
    UNION ALL
    SELECT 'bob_admin', '2020002002', 3, 'demo_admin', '陈予安', 'admin@campusclub.test',
           '$2y$10$bQxeC.n4hee5HPStuYr3BeXeD24XoDvR0sw32Wq2oXhXCAnYobIuu'
    UNION ALL
    SELECT 'charlie_cs', '2020003003', 2, 'demo_helper', '许知远', 'helper@campusclub.test',
           '$2y$10$0WmlddPY.GXgkF6k/IkKDOZ/JHEDTFM2vNCLi3./G4ZgVimamAIzy'
    UNION ALL
    SELECT 'david_user', '2021004004', 1, 'demo_student2', '周一诺', 'student2@campusclub.test',
           '$2y$10$Aa3Uhlxm1JjRT8zpaaKBC.ypBNwtFNxibqqR18WmwfSO8lHik0Moy'
    UNION ALL
    SELECT 'eva_user', '2022005005', 1, 'demo_student3', '沈乐', 'student3@campusclub.test',
           '$2y$10$qmzb/cjLcn8yT1z9t7pnAOw9jGYLJAk7r3Ml8OU1umaANJ8AN6KRu'
) AS fixture ON account.username = fixture.old_username
    AND account.id_card = fixture.old_id_card
    AND account.user_type = fixture.user_type
LEFT JOIN `user` AS occupied ON occupied.username = fixture.username
SET account.username = fixture.username,
    account.real_name = fixture.real_name,
    account.email = fixture.email,
    account.password = fixture.password
WHERE occupied.id IS NULL;
