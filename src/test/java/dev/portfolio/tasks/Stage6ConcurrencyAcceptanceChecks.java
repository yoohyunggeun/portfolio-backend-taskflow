package dev.portfolio.tasks;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import javax.sql.DataSource;
import java.sql.*;
import java.nio.file.*;
import java.nio.channels.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/** Selected concurrency acceptance cases, on one new disposable tenant. No schema/trigger change. */
public final class Stage6ConcurrencyAcceptanceChecks {
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    static final List<String> TABLES=List.of("app_user","project","project_member","app_session","task","task_event","task_deletion","task_restore_request");
    static final Path OWNED = Path.of("evidence/stage6-concurrency-owned.safe.json");
    static final List<String> checks = new ArrayList<>();
    static JdbcTemplate root, main;
    static DataSource adminSource;
    static DemoService demo;
    static TaskService service;
    static TaskService.Actor admin, member;
    static ObjectNode checkpoint;
    static String fixture, space, scope;
    static boolean cleaned, checkpointAccepted;
    static long purgeBlockedMillis;
    record Outcome(int status, Object result) {}
    interface Checked { void run() throws Exception; }
    static void ok(boolean value, String label) { if (!value) throw new AssertionError(label); checks.add(label); }
    static String id() { return UUID.randomUUID().toString(); }
    static ObjectNode object(String... fields) { var out=JSON.createObjectNode();for(int i=0;i<fields.length;i+=2)out.put(fields[i],fields[i+1]);return out; }
    static void regular(Path path) { for(Path at=path.toAbsolutePath();at!=null;at=at.getParent())if(Files.isSymbolicLink(at))throw new IllegalStateException("symlink_rejected"); }
    static void save() throws Exception {
        regular(OWNED);Path temp=Files.createTempFile(OWNED.getParent(),"concurrency-owned-",".tmp");
        try { Files.write(temp,JSON.writeValueAsBytes(checkpoint));try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE)){channel.force(true);}
            Files.move(temp,OWNED,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
    static void phase(String name,String status) throws Exception {
        if(!name.matches("[A-Z_]{1,80}")||!status.matches("[A-Z_]{1,40}"))throw new IllegalStateException("fixed_progress_label_required");
        if(checkpointAccepted){checkpoint.put("phase",name);save();}
        var progress=new LinkedHashMap<String,Object>();progress.put("status",status);progress.put("phase",name);
        progress.put("fixtureId",fixture);progress.put("checks",checks.size());progress.put("cases",List.copyOf(checks));
        progress.put("recordedAt",Instant.now().toString());progress.put("scope","selected native concurrency cases; no HTTP/PDF or whole campaign claim");
        String encoded=JSON.writerWithDefaultPrettyPrinter().writeValueAsString(progress);
        Files.writeString(Path.of("evidence/stage6-concurrency-progress.safe.json"),encoded);
        Path immutable=Path.of("evidence/stage6-concurrency-phase-"+name+"-"+status+".safe.json");regular(immutable);
        if(!Files.exists(immutable))Files.writeString(immutable,encoded,StandardOpenOption.CREATE_NEW);
    }
    static Object scalar(Object v) {
        if(v instanceof byte[] b)return HexFormat.of().formatHex(b);
        if(v instanceof Timestamp t)return t.toInstant().toString();
        if(v instanceof java.time.LocalDateTime t)return t.toString();
        if(v instanceof java.math.BigDecimal n)return n.toPlainString();return v;
    }
    static String projection() throws Exception {
        var all=new LinkedHashMap<String,List<String>>();
        for(String table:TABLES){var rows=new ArrayList<String>();for(var raw:root.queryForList("SELECT * FROM "+table)){
            var normalized=new TreeMap<String,Object>();raw.forEach((k,v)->normalized.put(k,scalar(v)));rows.add(JSON.writeValueAsString(normalized));
        }Collections.sort(rows);all.put(table,rows);}
        return TaskService.hash(JSON.writeValueAsString(all));
    }
    static void cleanup() throws Exception {
        if(!checkpointAccepted||checkpoint==null||!checkpoint.has("visitorHash"))return;
        String hash=checkpoint.path("visitorHash").asText();if(!hash.matches("[a-f0-9]{64}"))throw new IllegalStateException("owned_hash_required");
        var rows=demo.db.queryForList("SELECT id,scope_id,state FROM demo_space WHERE visitor_hash=?",hash);
        if(rows.isEmpty()){checkpoint.put("state","NO_ROW_OBSERVED");save();cleaned=true;return;}
        ok(rows.size()==1,"cleanup_unique_owned_generation");var row=rows.getFirst();String found=row.get("id").toString(),org=row.get("scope_id").toString();
        ok((space==null||space.equals(found))&&(scope==null||scope.equals(org)),"cleanup_exact_owned_space_scope");
        space=found;scope=org;TaskService.uuid(space);TaskService.uuid(scope);checkpoint.put("spaceId",space).put("scopeId",scope);save();
        demo.tx.execute(tx->{demo.control();var current=demo.db.queryForMap("SELECT * FROM demo_space WHERE id=? AND scope_id=? FOR UPDATE",space,scope);
            if(!"DELETED".equals(current.get("state")))demo.drain(current);return null;});demo.tick();
        ok("DELETED".equals(root.queryForObject("SELECT state FROM demo_space WHERE id=?",String.class,space)),"owned_tenant_deleted");
        checkpoint.put("state","DELETED");save();cleaned=true;
    }

    static String etag(Map<String,Object> row){return "\"v"+row.get("version")+"\"";}
    static Map<String,Object> create(String title){var body=object("title",title,"assigneeId",member.userId());var row=service.create(admin,scope,body);((ArrayNode)checkpoint.get("taskIds")).add(row.get("id").toString());try{save();}catch(Exception e){throw new IllegalStateException(e);}return row;}
    static List<Outcome> race(Callable<Object> left,Callable<Object> right)throws Exception{
        try(var pool=Executors.newFixedThreadPool(2)){var go=new CountDownLatch(1);var futures=new ArrayList<Future<Outcome>>();
            for(var call:List.of(left,right))futures.add(pool.submit(()->{go.await();try{return new Outcome(200,call.call());}catch(Problem p){return new Outcome(p.status,null);}}));
            go.countDown();return List.of(futures.get(0).get(12,TimeUnit.SECONDS),futures.get(1).get(12,TimeUnit.SECONDS));}
    }
    static void rejected403(String label,Checked work)throws Exception{String before=projection();try{work.run();throw new AssertionError("expected_current_role_rejection");}catch(Problem p){ok(p.status==403,label);}ok(before.equals(projection()),label+"_projection_exact");}
    static void run()throws Exception{
        ok(root.queryForObject("SELECT COUNT(*) FROM demo_space WHERE state<>'DELETED'",Long.class)==0,"api_stopped_no_active_tenant");String baseline=projection();
        String visitor=Base64.getUrlEncoder().withoutPadding().encodeToString(java.security.SecureRandom.getSeed(32));
        checkpoint=object("kind","TASKFLOW_CONCURRENCY_ACCEPTANCE_OWNED_V1","fixtureId",fixture,"visitorHash",DemoService.sha(visitor),"state","PROVISIONING");checkpoint.putArray("taskIds");checkpointAccepted=true;save();
        var request=object("visitorKey",visitor,"issuedAt",Instant.ofEpochMilli(System.currentTimeMillis()).toString(),"actorKey","adminA");var opened=demo.resolve(request);
        space=opened.get("spaceId").toString();scope=opened.get("scopeId").toString();checkpoint.put("spaceId",space).put("scopeId",scope).put("state","ACTIVE");save();admin=service.authenticate("Bearer "+opened.get("sessionToken"));var memberRequest=request.deepCopy();memberRequest.put("actorKey","memberAAdminB");member=service.authenticate("Bearer "+demo.resolve(memberRequest).get("sessionToken"));phase("OWNED","IN_PROGRESS");
        var edit=create("새 자기 동시 수정");String editId=edit.get("id").toString();var edits=race(()->service.change(admin,scope,editId,etag(edit),object("title","수정 하나"),"PATCH"),()->service.change(member,scope,editId,etag(edit),object("title","수정 둘"),"PATCH"));
        ok(edits.stream().filter(x->x.status()==200).count()==1&&edits.stream().filter(x->x.status()==412).count()==1,"same_version_two_edits_exact_200_412");
        ok(((Number)service.get(admin,scope,editId).get("version")).longValue()==2&&root.queryForObject("SELECT COUNT(*) FROM task_event WHERE project_id=? AND task_id=?",Long.class,scope,editId)==2,"edit_one_version_and_one_event_only");
        var transition=create("새 자기 전이 보관 경쟁");String tid=transition.get("id").toString();var pair=race(()->service.change(member,scope,tid,etag(transition),object("toStatus","IN_PROGRESS"),"TRANSITION"),()->service.change(admin,scope,tid,etag(transition),null,"ARCHIVE"));
        ok(pair.stream().filter(x->x.status()==200).count()==1&&pair.stream().filter(x->x.status()==412).count()==1,"same_version_transition_archive_exact_200_412");
        var current=service.get(admin,scope,tid);ok(((Number)current.get("version")).longValue()==2&&root.queryForObject("SELECT COUNT(*) FROM task_event WHERE project_id=? AND task_id=?",Long.class,scope,tid)==2,"transition_archive_one_version_one_event");
        if(current.get("archivedAt")==null)current=service.change(admin,scope,tid,etag(current),null,"ARCHIVE");
        String archivedTag=etag(current),restoreKey=id();var restored=service.restore(admin,scope,tid,archivedTag,restoreKey,JSON.createObjectNode());ok(restored.status()==200,"restore_original_request_recorded");
        var archivedAgain=service.change(admin,scope,tid,restored.etag(),null,"ARCHIVE");
        String beforeDelete=projection();try{root.update("DELETE FROM project_member WHERE project_id=? AND user_id=?",scope,member.userId());throw new AssertionError("referenced_member_deleted");}catch(org.springframework.dao.DataIntegrityViolationException expected){checks.add("real_foreign_key_rejects_referenced_member_removal");}ok(beforeDelete.equals(projection()),"foreign_key_rejection_all_eight_tables_exact");
        root.update("UPDATE project_member SET role='MEMBER' WHERE project_id=? AND user_id=?",scope,admin.userId());
        try{rejected403("current_member_cannot_restore",()->service.restore(admin,scope,tid,etag(archivedAgain),id(),JSON.createObjectNode()));rejected403("current_member_precedes_cached_restore_reply",()->service.restore(admin,scope,tid,archivedTag,restoreKey,JSON.createObjectNode()));}
        finally{root.update("UPDATE project_member SET role='ADMIN' WHERE project_id=? AND user_id=?",scope,admin.userId());}
        phase("ROLE_AND_FK","IN_PROGRESS");
        // Hold only this new membership row, then change its role before releasing it.
        try(Connection lock=adminSource.getConnection();var pool=Executors.newSingleThreadExecutor()){
            lock.setAutoCommit(false);try(var statement=lock.prepareStatement("SELECT role FROM project_member WHERE project_id=? AND user_id=? FOR UPDATE")){statement.setString(1,scope);statement.setString(2,admin.userId());try(var rows=statement.executeQuery()){ok(rows.next(),"own_member_row_locked");}}
            var began=new CountDownLatch(1);var result=pool.submit(()->{began.countDown();try{service.restore(admin,scope,tid,etag(archivedAgain),id(),JSON.createObjectNode());return 200;}catch(Problem p){return p.status;}});
            ok(began.await(2,TimeUnit.SECONDS),"restore_worker_started");
            // Assert actual MySQL wait, not merely a pending Future. All lock objects are this schema's member row.
            boolean observed=false;long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);
            while(System.nanoTime()<until){if(root.queryForObject("SELECT COUNT(*) FROM performance_schema.data_lock_waits w JOIN performance_schema.data_locks b ON b.ENGINE_LOCK_ID=w.BLOCKING_ENGINE_LOCK_ID WHERE b.OBJECT_SCHEMA=DATABASE() AND b.OBJECT_NAME='project_member' AND b.THREAD_ID=(SELECT THREAD_ID FROM performance_schema.threads WHERE PROCESSLIST_ID=?)",Long.class,connectionId(lock))>0){observed=true;break;}Thread.sleep(10);}
            ok(observed,"restore_observed_waiting_for_owned_membership_lock");try(var update=lock.prepareStatement("UPDATE project_member SET role='MEMBER' WHERE project_id=? AND user_id=?")){update.setString(1,scope);update.setString(2,admin.userId());ok(update.executeUpdate()==1,"own_member_role_changed_under_lock");}lock.commit();ok(result.get(5,TimeUnit.SECONDS)==403,"restore_rechecks_committed_current_role_after_lock_wait");
        }finally{root.update("UPDATE project_member SET role='ADMIN' WHERE project_id=? AND user_id=?",scope,admin.userId());}
        phase("MEMBERSHIP_LOCK_RECHECK","IN_PROGRESS");
        var deleteCandidate=service.change(admin,scope,editId,etag(service.get(admin,scope,editId)),null,"ARCHIVE");String deleteTag=etag(deleteCandidate);
        var restorePurge=race(()->service.restore(admin,scope,editId,deleteTag,id(),JSON.createObjectNode()),()->service.purge(admin,scope,editId,deleteTag,id()));
        ok(restorePurge.stream().filter(x->x.status()==200).count()==1&&restorePurge.stream().filter(x->x.status()==412||x.status()==404).count()==1,"restore_purge_exact_single_winner_and_stale_or_deleted_loser");
        long exists=root.queryForObject("SELECT COUNT(*) FROM task WHERE project_id=? AND id=?",Long.class,scope,editId);long receipts=root.queryForObject("SELECT COUNT(*) FROM task_deletion WHERE project_id=? AND task_id=?",Long.class,scope,editId);
        if(exists==1){var surviving=service.get(admin,scope,editId);ok(receipts==0&&surviving.get("archivedAt")==null&&((Number)surviving.get("version")).longValue()==4,"restore_winner_preserves_task_without_delete_receipt");}
        else ok(exists==0&&receipts==1&&root.queryForObject("SELECT COUNT(*) FROM task_event WHERE project_id=? AND task_id=?",Long.class,scope,editId)==0,"purge_winner_removes_task_events_and_keeps_one_receipt");
        phase("RESTORE_PURGE_RACE","IN_PROGRESS");cleanup();ok(baseline.equals(projection()),"original_eight_tables_exact_after_cleanup");
        phase("CLEANED","SELECTED_CASES_PASS");Files.writeString(Path.of("evidence/stage6-concurrency-acceptance.safe.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of("result","PASS","cases",checks,"checks",checks.size(),"scope","selected native race and current membership cases; no admission HTTP quota or full campaign claim","newTenant",1,"newTasks",2,"schemaOrTriggerChanges",false,"counterInjection",false,"defensiveAssigneeNotMember","unreachable by valid persisted FK member deletion; FK rejection measured separately")));
    }
    static long connectionId(Connection c)throws SQLException{try(var s=c.createStatement();var r=s.executeQuery("SELECT CONNECTION_ID()")){r.next();return r.getLong(1);}}
    static DataSource bounded(DataSource source) {
        return new AbstractDataSource(){public Connection getConnection()throws SQLException{Connection c=source.getConnection();
            try(var statement=c.createStatement()){statement.execute("SET SESSION innodb_lock_wait_timeout=2");return c;}catch(SQLException failure){c.close();throw failure;}}
            public Connection getConnection(String user,String password)throws SQLException{throw new SQLFeatureNotSupportedException("fixed_runtime_credentials_only");}};
    }
    public static void main(String[] args) throws Exception {
        boolean cleanupOnly=args.length==1&&"--cleanup-owned".equals(args[0]);if(!(args.length==0||cleanupOnly))throw new IllegalArgumentException("fixed_mode_only");
        Stage6Fixture.run();regular(OWNED);if(!cleanupOnly&&Files.exists(OWNED))throw new IllegalStateException("existing_checkpoint_cleanup_only");
        var runtime=bounded(Stage6Fixture.runtime());adminSource=Stage6Fixture.admin();root=new JdbcTemplate(adminSource);main=new JdbcTemplate(runtime);fixture=RuntimeConfig.value("FIXTURE_ID");
        var managerTx=new JdbcTransactionManager(runtime);demo=new DemoService(main,managerTx,JSON);demo.timer.shutdownNow();demo.timer.awaitTermination(3,TimeUnit.SECONDS);
        service=new TaskService(main,managerTx,JSON);
        Path lockPath=Path.of("evidence/stage6-concurrency-owned.lock");regular(OWNED);regular(lockPath);try(var channel=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.tryLock()){
            if(lock==null)throw new IllegalStateException("single_owned_test_worker_required");
            try {if(cleanupOnly){if(!Files.isRegularFile(OWNED)||Files.size(OWNED)>65536)throw new IllegalStateException("bounded_owned_checkpoint_required");checkpoint=(ObjectNode)JSON.readTree(Files.readAllBytes(OWNED));
                    ok("TASKFLOW_CONCURRENCY_ACCEPTANCE_OWNED_V1".equals(checkpoint.path("kind").asText())&&fixture.equals(checkpoint.path("fixtureId").asText()),"cleanup_same_fixed_fixture_checkpoint");
                    ok(checkpoint.path("visitorHash").asText().matches("[a-f0-9]{64}")&&checkpoint.path("taskIds").isArray()&&checkpoint.path("taskIds").size()<=2,"cleanup_checkpoint_hash_and_bounded_ids");
                    checkpointAccepted=true;
                    space=checkpoint.path("spaceId").asText(null);scope=checkpoint.path("scopeId").asText(null);cleanup();System.out.println("TASKFLOW_CONCURRENCY_OWNED_CLEANUP_ONLY");
                }else run();
            }catch(Throwable failure){String label=failure.getMessage()!=null&&failure.getMessage().matches("[a-z0-9_]{1,150}")?failure.getMessage():"private_details_suppressed";
                if(checkpointAccepted)try{phase(checkpoint.path("phase").asText("STOPPED"),"FAIL");}catch(Exception ignored){/* Preserve original failure; cleanup remains independent. */}
                System.err.println("TASKFLOW_CONCURRENCY_STOP label="+label+" completedAssertions="+checks.size());throw new IllegalStateException("concurrency_acceptance_failed");
            }finally{try{if(!cleaned)cleanup();}finally{demo.stop();}}
        }
    }
}
