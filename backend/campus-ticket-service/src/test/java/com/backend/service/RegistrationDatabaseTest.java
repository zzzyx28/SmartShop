package com.backend.service;
import com.backend.client.UserClient;
import com.backend.contract.ActivityHistoryPage;
import com.backend.contract.ActivityPhase;
import com.backend.contract.UserDto;
import com.backend.entity.Activity;
import com.backend.entity.TicketTier;
import com.backend.messaging.OutboxStore;
import com.backend.service.impl.*;
import com.backend.util.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.util.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
@SpringBootTest(classes=RegistrationDatabaseTest.Config.class,webEnvironment=SpringBootTest.WebEnvironment.NONE,properties={
 "spring.application.name=registration-test","spring.config.import=","spring.cloud.nacos.discovery.enabled=false","spring.cloud.nacos.config.enabled=false",
 "spring.cloud.nacos.config.import-check.enabled=false","spring.cloud.sentinel.enabled=false","app.messaging.enabled=false",
 "spring.flyway.locations=classpath:db/migration","spring.datasource.hikari.maximum-pool-size=20","management.tracing.enabled=false"})
@Testcontainers(disabledWithoutDocker=true)
class RegistrationDatabaseTest {
 @Container static final MySQLContainer<?> MYSQL=new MySQLContainer<>("mysql:8.0.46");
 @DynamicPropertySource static void db(DynamicPropertyRegistry p){p.add("spring.datasource.url",MYSQL::getJdbcUrl);p.add("spring.datasource.username",MYSQL::getUsername);p.add("spring.datasource.password",MYSQL::getPassword);}
 @SpringBootConfiguration @EnableAutoConfiguration @MapperScan("com.backend.dao.mapper")
 @Import({RegistrationServiceImpl.class,ActivityServiceImpl.class,RegistrationCommandService.class,WaitlistService.class,TicketWriteLocks.class,OutboxStore.class}) static class Config{}
 @Autowired RegistrationCommandService commands; @Autowired WaitlistService waitlist;@Autowired ActivityService activities;@Autowired JdbcTemplate jdbc;@Autowired PlatformTransactionManager manager;
 @MockitoBean UserClient users;
 @MockitoSpyBean OutboxStore outbox;
 @BeforeEach void setup(){
  for(String table:List.of("registration_operation","outbox_event","waitlist","registration","ticket_tier","activity"))jdbc.update("DELETE FROM "+table);
  var now = ActivityPhase.campusNow();
  jdbc.update("INSERT INTO activity(id,activity_code,title,club_name,activity_type,venue,registration_start,event_start,status) VALUES(10,'TEST','Concurrency','Club','Lecture','Hall',?,?,1)", now.minusHours(1), now.plusDays(1));
  jdbc.update("INSERT INTO ticket_tier(id,activity_id,ticket_code,tier_name,price,capacity,is_default) VALUES(100,10,'TICKET','Standard',0,10,1)");
  when(users.getById(anyLong())).thenAnswer(call->{UserDto u=new UserDto();u.setId(call.getArgument(0));return u;});
  identity(1L);
 }
 @AfterEach void clean(){RequestContextHolder.resetRequestAttributes();}
 private void identity(long id){var request=new MockHttpServletRequest();request.setAttribute(AuthConstants.ATTR_USER_ID,id);request.setAttribute(AuthConstants.ATTR_USER_TYPE,1);RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));}
 private int count(String table){return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
 private int capacity(){return jdbc.queryForObject("SELECT capacity FROM ticket_tier WHERE id=100",Integer.class);}
 private void addOtherTier(int capacity) {
  jdbc.update("""
    INSERT INTO ticket_tier(id,activity_id,ticket_code,tier_name,price,capacity,is_default)
    VALUES(101,10,'OTHER','Other',0,?,0)
    """, capacity);
 }
 private List<Future<?>> parallel(int n,java.util.function.IntConsumer action)throws Exception{
  try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
   var gate=new CountDownLatch(1);List<Future<?>> futures=new ArrayList<>();
   for(int i=0;i<n;i++){final int index=i;futures.add(executor.submit(()->{try{gate.await();action.accept(index);}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{RequestContextHolder.resetRequestAttributes();}}));}
   gate.countDown();for(var future:futures)future.get(60,TimeUnit.SECONDS);return futures;
  }
 }
 @Test void hundredUsersCompeteForTenSeatsWithoutOverselling()throws Exception{
  AtomicInteger succeeded=new AtomicInteger();
  parallel(100,i->{identity(i+1);try{commands.create((long)i+1,10L,null,"load-"+i);succeeded.incrementAndGet();}catch(RuntimeException expected){}});
  assertEquals(10,succeeded.get());assertEquals(10,count("registration"));assertEquals(0,capacity());assertEquals(10,count("outbox_event"));
 }

 @Test void activityHistoryIncludesClosedActivitiesAndPaginatesStableDateBoundaries(){
  String insert = """
    INSERT INTO activity(id,activity_code,title,club_name,activity_type,venue,registration_start,event_start,status)
    VALUES(?, ?, '历史活动', '社团', '历史测试', '图书馆', '2025-12-13 00:00:00', ?, ?)
    """;
  jdbc.update(insert, 20L, "EARLY", "2025-12-13 23:59:59", 1);
  jdbc.update(insert, 21L, "FIRST", "2025-12-14 00:00:00", 1);
  for (int id = 22; id <= 32; id++) {
   jdbc.update(insert, (long) id, "HISTORY-" + id, "2026-12-14 23:59:59", 0);
  }
  jdbc.update(insert, 33L, "LATE", "2026-12-15 00:00:00", 1);

  LocalDate start = LocalDate.of(2025, 12, 14);
  LocalDate end = LocalDate.of(2026, 12, 14);
  var first = activities.searchActivityHistory(start, end, 1, "历史测试", "书馆");
  var second = activities.searchActivityHistory(start, end, 2, "历史测试", "书馆");
  assertEquals(12, first.total());
  assertEquals(10, first.activities().size());
  assertEquals(32L, first.activities().getFirst().id());
  assertTrue(first.hasMore());
  assertEquals(List.of(22L, 21L), second.activities().stream().map(ActivityHistoryPage.Item::id).toList());
  assertFalse(second.hasMore());
  assertTrue(activities.searchActivityHistory(start, end, 3, "历史测试", "书馆").activities().isEmpty());
  assertEquals(0, activities.searchActivityHistory(start, end, 1, "历史测试", "体育馆").total());
 }

 @Test void registrationAndWaitlistRespectTheActivityWindow(){
  LocalDateTime now = ActivityPhase.campusNow();
  jdbc.update("UPDATE activity SET registration_start=?,event_start=? WHERE id=10", now.plusHours(1), now.plusHours(2));
  assertEquals(ActivityPhase.SCHEDULED, activities.getById(10L).getPhase());
  assertEquals("活动报名尚未开始", assertThrows(IllegalStateException.class,
      () -> commands.create(1L, 10L, null, "too-early")).getMessage());

  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  assertThrows(IllegalStateException.class, () -> waitlist.join(10L, 100L));
  jdbc.update("UPDATE activity SET registration_start=?,event_start=?,event_end=? WHERE id=10",
      now.minusHours(2), now.minusHours(1), now.plusHours(1));
  assertEquals(ActivityPhase.IN_PROGRESS, activities.getById(10L).getPhase());
  assertEquals("活动已开始，报名已截止", assertThrows(IllegalStateException.class,
      () -> waitlist.join(10L, 100L)).getMessage());
  assertThrows(IllegalStateException.class, () -> commands.create(1L, 10L, null, "too-late"));
  assertEquals(0, count("registration"));
  assertEquals(0, count("waitlist"));
 }

 @Test void releasingASeatAfterTheActivityStartsDoesNotPromoteTheQueue(){
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id=100");
  long original = commands.create(1L, 10L, null, "last-seat").registration().getId();
  identity(2L);
  long waiting = waitlist.join(10L, 100L).id();
  var now = ActivityPhase.campusNow();
  jdbc.update("UPDATE activity SET registration_start=?,event_start=? WHERE id=10", now.minusHours(2), now.minusHours(1));
  identity(1L);
  assertTrue(commands.cancel(original, "cancel-after-start").cancelled());
  waitlist.reconcile();
  assertEquals("WAITING", jdbc.queryForObject("SELECT status FROM waitlist WHERE id=?", String.class, waiting));
  assertEquals(1, capacity());
  assertEquals(1, count("registration"));
 }
 @Test void concurrentSameOperationReturnsOneCommittedReceipt()throws Exception{
  Set<Long> ids=ConcurrentHashMap.newKeySet();parallel(20,i->{identity(1);ids.add(commands.create(1L,10L,null,"same-key").registration().getId());});
  assertEquals(1,ids.size());assertEquals(1,count("registration_operation"));assertEquals(1,count("registration"));assertEquals(1,count("outbox_event"));assertEquals(9,capacity());
 }
 @Test void duplicateUserDifferentKeysCannotConsumeTwoSeats()throws Exception{
  AtomicInteger succeeded=new AtomicInteger();parallel(20,i->{identity(1);try{commands.create(1L,10L,null,"different-"+i);succeeded.incrementAndGet();}catch(RuntimeException expected){}});
  assertEquals(1,succeeded.get());assertEquals(9,capacity());assertEquals(1,count("outbox_event"));
 }
 @Test void cancelRaceRestoresCapacityOnce()throws Exception{
  long id=commands.create(1L,10L,null,"create").registration().getId();AtomicInteger succeeded=new AtomicInteger();
  parallel(20,i->{identity(1);try{if(commands.cancel(id,"cancel-"+i).cancelled())succeeded.incrementAndGet();}catch(RuntimeException expected){}});
  assertEquals(1,succeeded.get());assertEquals(10,capacity());assertEquals(2,count("outbox_event"));
 }
 @Test void conflictAndReplayAfterLostResponse(){
  var first=commands.create(1L,10L,null,"receipt");reset(users);when(users.getById(anyLong())).thenThrow(new IllegalStateException("offline"));
  assertEquals(first,commands.create(1L,10L,null,"receipt"));assertEquals(first,commands.find("receipt"));
  assertThrows(IllegalStateException.class,()->commands.create(1L,11L,null,"receipt"));assertEquals(9,capacity());
 }
 @Test void rollbackRemovesBusinessOperationAndOutbox(){
  assertThrows(IllegalStateException.class,()->new TransactionTemplate(manager).execute(s->{commands.create(1L,10L,null,"rollback");throw new IllegalStateException("simulated failure after insert");}));
  assertEquals(0,count("registration"));assertEquals(0,count("registration_operation"));assertEquals(0,count("outbox_event"));assertEquals(10,capacity());
 }
 @Test void operationsCannotBeReadByAnotherUser(){commands.create(1L,10L,null,"private");identity(2);assertNull(commands.find("private"));}
 @Test void cancellationPromotesQueueInOrder() {
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id=100");
  long registration=commands.create(1L,10L,null,"first").registration().getId();
  identity(2);waitlist.join(10L,100L);identity(3);waitlist.join(10L,100L);
  identity(1);commands.cancel(registration,"cancel-first");
  assertEquals(1,capacity());
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM waitlist WHERE status='PROMOTED'",Integer.class));
  identity(4);
  assertThrows(IllegalStateException.class,()->commands.create(4L,10L,null,"cannot-bypass-queue"));
  waitlist.reconcile();
  assertEquals(0,capacity());
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM registration WHERE user_id=2 AND status=1",Integer.class));
  assertEquals("PROMOTED",jdbc.queryForObject("SELECT status FROM waitlist WHERE user_id=2",String.class));
  assertEquals("WAITING",jdbc.queryForObject("SELECT status FROM waitlist WHERE user_id=3",String.class));
 }
 @Test void parallelCancellationPromotesOnlyOnce() throws Exception {
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id=100");
  long registration=commands.create(1L,10L,null,"first").registration().getId();
  identity(2);waitlist.join(10L,100L);identity(3);waitlist.join(10L,100L);
  parallel(20,i->{identity(1);try{commands.cancel(registration,"cancel-race-"+i);}catch(RuntimeException ignored){}});
  parallel(4,i->waitlist.reconcile());
  assertEquals(0,capacity());
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM registration WHERE status=1",Integer.class));
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM waitlist WHERE status='PROMOTED'",Integer.class));
 }
 @Test void failedPromotionRollsBackAndCanBeRetried() {
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id=100");
  long registration = commands.create(1L,10L,null,"first").registration().getId();
  identity(2);
  var joined = waitlist.join(10L,100L);
  identity(1);
  commands.cancel(registration,"cancel-first");
  doThrow(new IllegalStateException("simulated outbox failure")).doCallRealMethod()
    .when(outbox).append(eq("REGISTRATION"),any());

  waitlist.reconcile();
  assertEquals(1,capacity());
  assertEquals(1,count("registration"));
  assertEquals(2,count("outbox_event"));
  assertEquals("WAITING",jdbc.queryForObject("SELECT status FROM waitlist WHERE id=?",String.class,joined.id()));

  waitlist.reconcile();
  assertEquals(0,capacity());
  assertEquals(2,count("registration"));
  assertEquals(3,count("outbox_event"));
  assertEquals("PROMOTED",jdbc.queryForObject("SELECT status FROM waitlist WHERE id=?",String.class,joined.id()));
 }
 @Test void userCannotHoldRegistrationAndWaitlistAcrossTiers() {
  addOtherTier(0);
  commands.create(1L,10L,null,"first");
  assertThrows(IllegalStateException.class,()->waitlist.join(10L,101L));
 }
 @Test void registrationAndWaitlistRaceAcrossTiersForSameUser() throws Exception {
  addOtherTier(0);
  var successes = new AtomicInteger();
  parallel(2,i -> {
   identity(1);
   try {
    if (i == 0) {
     commands.create(1L,10L,null,"register");
    } else {
     waitlist.join(10L,101L);
    }
    successes.incrementAndGet();
   } catch (IllegalStateException expected) {
    assertTrue(Set.of("您已加入候补，请先退出候补", "已有报名或候补").contains(expected.getMessage()));
   }
  });
  assertEquals(1,successes.get());
  assertEquals(1,count("registration")+count("waitlist"));
  assertEquals(10-count("registration"),capacity());
 }
 @Test void registrationOnAnotherTierCommitsWhileFirstTierIsLocked() {
  addOtherTier(10);
  try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
   new TransactionTemplate(manager).executeWithoutResult(status -> {
    commands.create(1L,10L,null,"hold-first-tier");
    var second = executor.submit(() -> {
     identity(2);
     try {
      return commands.create(2L,10L,"Other","other-tier");
     } finally {
      clean();
     }
    });
    var receipt = assertDoesNotThrow(() -> second.get(5,TimeUnit.SECONDS));
    assertEquals(101L,receipt.registration().getTicketTierId());
   });
  }
  assertEquals(2,count("registration"));
 }
 @Test void soldOutRegistrationRejectsWithoutWaitingForTheTierLock() {
  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
   new TransactionTemplate(manager).executeWithoutResult(status -> {
    jdbc.queryForObject("SELECT id FROM ticket_tier WHERE id=100 FOR UPDATE",Long.class);
    var attempt = executor.submit(() -> {
     identity(1);
     try {
      return assertThrows(IllegalStateException.class, () -> commands.create(1L,10L,null,"sold-out"));
     } finally {
      clean();
     }
    });
    var rejected = assertDoesNotThrow(() -> attempt.get(5,TimeUnit.SECONDS));
    assertEquals("所选票档名额已满",rejected.getMessage());
   });
  }
  assertEquals(0,count("registration"));
 }
 @Test void reconcilerSkipsBusyTierAndStillPromotesOnAnotherTier() {
  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  addOtherTier(0);
  identity(2);
  var first = waitlist.join(10L,100L);
  identity(3);
  var second = waitlist.join(10L,101L);
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id IN (100,101)");
  try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
   new TransactionTemplate(manager).executeWithoutResult(status -> {
    jdbc.queryForObject("SELECT id FROM ticket_tier WHERE id=100 FOR UPDATE",Long.class);
    var worker = executor.submit(waitlist::reconcile);
    assertDoesNotThrow(() -> worker.get(5,TimeUnit.SECONDS));
   });
  }
  assertEquals("WAITING",jdbc.queryForObject("SELECT status FROM waitlist WHERE id=?",String.class,first.id()));
  assertEquals("PROMOTED",jdbc.queryForObject("SELECT status FROM waitlist WHERE id=?",String.class,second.id()));
  waitlist.reconcile();
  assertEquals("PROMOTED",jdbc.queryForObject("SELECT status FROM waitlist WHERE id=?",String.class,first.id()));
 }
 @Test void duplicateJoinSameTierIsIdempotent() {
  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  identity(2);
  var first=waitlist.join(10L,100L);var second=waitlist.join(10L,100L);
  assertEquals(first.id(),second.id());
  assertEquals("WAITING",second.status());
  assertEquals(1,second.position());
  assertEquals(1,count("waitlist"));
 }
 @Test void leaveIsIdempotent() {
  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  identity(2);
  var joined=waitlist.join(10L,100L);
  waitlist.leave(joined.id());waitlist.leave(joined.id());
  assertEquals("CANCELLED",jdbc.queryForObject("SELECT status FROM waitlist WHERE id=?",String.class,joined.id()));
 }
 @Test void joinRejectsWhenSeatAvailableWithoutQueue() {
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id=100");
  identity(2);
  assertThrows(IllegalStateException.class,()->waitlist.join(10L,100L));
 }
 @Test void closingActivityStopsPromotionAndReconcileResumes() {
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id=100");
  long registration=commands.create(1L,10L,null,"first").registration().getId();
  identity(2);waitlist.join(10L,100L);
  Activity close=new Activity();close.setId(10L);close.setStatus(0);
  assertTrue(activities.updateWithTiers(close));
  identity(1);commands.cancel(registration,"cancel-after-close");
  assertEquals(1,capacity());
  assertEquals("WAITING",jdbc.queryForObject("SELECT status FROM waitlist WHERE user_id=2",String.class));
  Activity reopen=new Activity();reopen.setId(10L);reopen.setStatus(1);
  assertTrue(activities.updateWithTiers(reopen));
  waitlist.reconcile();
  assertEquals(0,capacity());
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM registration WHERE user_id=2 AND status=1",Integer.class));
  assertEquals("PROMOTED",jdbc.queryForObject("SELECT status FROM waitlist WHERE user_id=2",String.class));
 }
 @Test void activityWithWaitlistCannotChangeTierButCanClose() {
  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  identity(2);waitlist.join(10L,100L);
  Activity change=new Activity();change.setId(10L);change.setStatus(1);
  TicketTier tier=new TicketTier();tier.setId(100L);tier.setCapacity(5);change.setTierList(List.of(tier));
  assertThrows(IllegalStateException.class,()->activities.updateWithTiers(change));
  Activity close=new Activity();close.setId(10L);close.setStatus(0);
  assertTrue(activities.updateWithTiers(close));
 }
 @Test void deleteActivityBlockedByWaitlist() {
  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  identity(2);waitlist.join(10L,100L);
  assertThrows(IllegalStateException.class,()->activities.deleteActivity(10L));
 }
 @Test void positionReflectsQueueOrder() {
  jdbc.update("UPDATE ticket_tier SET capacity=0 WHERE id=100");
  identity(2);waitlist.join(10L,100L);
  identity(3);waitlist.join(10L,100L);
  var rows=waitlist.mine();
  assertEquals(1,rows.size());
  assertEquals(2,((Number)rows.getFirst().get("position")).intValue());
 }
 @Test void joinRetryAfterImmediatePromotionIsIdempotent() {
  jdbc.update("UPDATE ticket_tier SET capacity=1 WHERE id=100");
  long registration=commands.create(1L,10L,null,"first").registration().getId();
  identity(2);waitlist.join(10L,100L);
  identity(1);commands.cancel(registration,"cancel-first");
  waitlist.reconcile();
  identity(2);
  var retry=waitlist.join(10L,100L);
  assertEquals("PROMOTED",retry.status());
  assertEquals(0,capacity());
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM registration WHERE user_id=2 AND status=1",Integer.class));
 }
}
