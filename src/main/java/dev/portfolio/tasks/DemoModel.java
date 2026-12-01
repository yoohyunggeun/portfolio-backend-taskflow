package dev.portfolio.tasks;
import java.time.*;import java.sql.Timestamp;import java.util.*;

/** Fixed SQL model adapter; visitor input is never used as table/column names. */
final class DemoModel{
 static boolean task(){return true;}
 static String dbUrl(){return Guard.env("TM_DB_URL");}
 static Map<String,String> roles(){return Map.of("adminA","ADMIN","memberAAdminB","MEMBER","memberB","MEMBER");}
 static String display(String key){return switch(key){case"adminA"->"체험 관리자";case"memberAAdminB"->"기획 담당";default->"개발 담당";};}
 static void seed(DemoService d,String space,String scope,Instant end){
  d.db.update("INSERT INTO project(id,name,created_at) VALUES(?,?,UTC_TIMESTAMP(6))",scope,"나의 업무 체험");
  for(var r:new TreeMap<>(roles()).entrySet()){String id=UUID.randomUUID().toString();d.db.update("INSERT INTO app_user(id,display_name) VALUES(?,?)",id,display(r.getKey()));d.db.update("INSERT INTO project_member VALUES(?,?,?)",scope,id,r.getValue());d.db.update("INSERT INTO demo_actor(space_id,actor_key,user_id,role,display_name) VALUES(?,?,?,?,?)",space,r.getKey(),id,r.getValue(),display(r.getKey()));d.db.update("INSERT INTO app_session(token_hash,user_id,expires_at,revoked_at) VALUES(?,?,?,NULL)",DemoService.sha(d.token(space,r.getKey())),id,Timestamp.from(end));}
 }
 static void clean(DemoService d,String space,String scope){
  if(d.db.queryForObject("SELECT COUNT(*) FROM demo_space WHERE id=? AND scope_id=? AND state='DRAINING'",Long.class,space,scope)!=1)throw new IllegalStateException("demo_cleanup_scope");
  var actors=d.db.queryForList("SELECT user_id FROM demo_actor WHERE space_id=?",space);
  for(var a:actors)if(d.db.queryForObject("SELECT COUNT(*) FROM project_member WHERE user_id=? AND project_id<>?",Long.class,a.get("user_id"),scope)!=0)throw new IllegalStateException("demo_cross_scope_actor");
  for(String t:List.of("task_restore_request","task_deletion","task_event","task"))d.db.update("DELETE FROM "+t+" WHERE project_id=?",scope);
  d.db.update("DELETE FROM demo_request WHERE space_id=?",space);d.db.update("DELETE FROM demo_lease WHERE space_id=?",space);
  for(var a:actors)d.db.update("DELETE FROM app_session WHERE user_id=?",a.get("user_id"));
  d.db.update("DELETE FROM project_member WHERE project_id=?",scope);d.db.update("DELETE FROM project WHERE id=?",scope);d.db.update("DELETE FROM demo_actor WHERE space_id=?",space);
  for(var a:actors)d.db.update("DELETE FROM app_user WHERE id=?",a.get("user_id"));
 }
}
