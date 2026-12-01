package dev.portfolio.tasks;
import java.util.*;import java.util.function.Supplier;import com.fasterxml.jackson.databind.*;

/** Adds atomic idempotency only to visitor Taskflow writes that predate the core key contract. */
final class DemoTaskRequests{

 @SuppressWarnings("unchecked") static <T>T run(TaskService s,Supplier<T> action){var l=DemoService.CURRENT.get();if(l==null||!l.taskCached())return action.get();
  var a=new TaskService.Actor(l.user(),l.sessionHash());s.currentSession(a);String role=s.writeRole(a,l.scope());
  var records=s.db.queryForList("SELECT * FROM demo_request WHERE space_id=? AND actor_id=? AND request_key=? FOR UPDATE",l.space(),l.user(),l.key());if(records.size()!=1)throw new IllegalStateException("demo_attempt_missing");var record=records.getFirst();
  if(!l.fingerprint().equals(record.get("request_sha")))throw new Problem(409,"idempotency_conflict");
  boolean create=l.method().equals("POST")&&l.path().endsWith("/tasks"),archive=l.path().endsWith("/archive"),transition=l.path().endsWith("/transitions");JsonNode body;try{body=l.body().length==0?s.json.createObjectNode():s.json.readTree(l.body());}catch(Exception e){throw Problem.bad();}
  String resource=(String)record.get("resource_id");boolean adminOnly=archive||l.method().equals("PATCH")&&body.has("assigneeId");
  if(create&&!role.equals("ADMIN")&&!l.user().equals(body.path("assigneeId").asText()))throw new Problem(403,"forbidden");
  Map<String,Object> current=null;if(record.get("response_json")!=null){
   if(Boolean.TRUE.equals(record.get("admin_only"))&&!role.equals("ADMIN"))throw new Problem(403,"forbidden");
   if(s.db.queryForObject("SELECT COUNT(*) FROM task_deletion WHERE project_id=? AND task_id=?",Long.class,l.scope(),resource)>0||((Number)record.get("response_status")).intValue()==410)throw new Problem(410,"already_deleted");
   current=s.find(l.scope(),resource,false);if(!create&&!role.equals("ADMIN")&&(adminOnly||!l.user().equals(current.get("assigneeId"))))throw new Problem(403,"forbidden");
   try{DemoService.REPLAYED.set(true);return(T)s.json.readValue(record.get("response_json").toString(),LinkedHashMap.class);}catch(Problem e){throw e;}catch(Exception e){throw new IllegalStateException("demo_replay_encoding");}
  }
  if(!create){String[] parts=l.path().split("/");String id=parts[6];current=s.find(l.scope(),id,false);if(transition&&"DONE".equals(current.get("status")))adminOnly=true;}
  T result=action.get();if(!(result instanceof Map<?,?> row))throw new IllegalStateException("demo_task_result");
  String encoded;try{encoded=s.json.writeValueAsString(row);}catch(Exception e){throw new IllegalStateException("demo_task_response");}s.db.update("UPDATE demo_request SET response_json=?,response_status=?,etag=?,resource_id=?,admin_only=? WHERE space_id=? AND actor_id=? AND request_key=?",encoded,create?201:200,"\"v"+row.get("version")+"\"",row.get("id"),adminOnly,l.space(),l.user(),l.key());return result;
 }
 static void scrub(TaskService s,String project,String id){String body;try{body=s.json.writeValueAsString(Map.of("id",id,"deleted",true));}catch(Exception e){throw new IllegalStateException("demo_task_scrub");}s.db.update("UPDATE demo_request r JOIN demo_space d ON d.id=r.space_id SET r.response_json=?,r.response_status=410,r.etag=NULL WHERE d.scope_id=? AND r.resource_id=?",body,project,id);}
}
