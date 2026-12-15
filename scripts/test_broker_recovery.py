#!/usr/bin/env python3
"""Verify an Outbox event survives a local RocketMQ outage and is delivered after restart."""
import importlib.util,subprocess,time,uuid
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo
ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('smoke',ROOT/'scripts/smoke_cloud.py');smoke=importlib.util.module_from_spec(spec);spec.loader.exec_module(smoke)
code,data=smoke.request('/auth/login','POST',{'username':'demo_student','password':'Campus123','role':'user'});assert code==200;token=data['data']
now = datetime.now(ZoneInfo('Asia/Shanghai')).strftime('%Y-%m-%d %H:%M:%S')
candidate = smoke.sql('campus_ticket', f"""
 SELECT id FROM activity WHERE activity_code LIKE 'SMOKE-%' AND status=1
 AND registration_start <= '{now}' AND event_start > '{now}' ORDER BY id DESC LIMIT 1
 """)
if not candidate:
 raise SystemExit('请先运行 scripts/smoke_cloud.py，创建一场当前可报名的联调活动。')
activity = int(candidate)
marker = uuid.uuid4().hex[:10]
subprocess.run(['docker','compose','stop','rocketmq'],cwd=ROOT,check=True,stdout=subprocess.DEVNULL)
try:
 response=smoke.request('/registration','POST',{'userId':1,'activityId':activity,'tierName':'Standard'},token,{'Idempotency-Key':'broker-'+marker});assert response[0]==200,response
 registration=response[1]['data']['id'];time.sleep(5)
 event=smoke.sql('campus_ticket',f"SELECT event_id FROM outbox_event WHERE event_type='REGISTRATION' AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.registrationId'))='{registration}'")
 state=smoke.sql('campus_ticket',f"SELECT status FROM outbox_event WHERE event_id='{event}'");assert state=='PENDING',state
finally:
 subprocess.run(['docker','compose','up','-d','rocketmq'],cwd=ROOT,check=True,stdout=subprocess.DEVNULL)
smoke.wait(lambda:smoke.sql('campus_user',f"SELECT status FROM notification_task WHERE event_id='{event}'")=='SENT',40,'outbox did not recover')
cancel=smoke.request(f'/registration/{registration}/cancel','PUT',None,token,{'Idempotency-Key':'broker-cancel-'+marker});assert cancel[0]==200,cancel
print('Broker recovery passed: committed event remained pending and was delivered after RocketMQ restarted.')
