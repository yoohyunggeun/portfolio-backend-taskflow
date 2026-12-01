package dev.portfolio.tasks;

import com.fasterxml.jackson.databind.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.sql.Timestamp;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@Service
class TaskService {
    final JdbcTemplate db; final TransactionTemplate tx; final ObjectMapper json;
    final byte[] cursorKey=new byte[32];
    TaskService(JdbcTemplate db,PlatformTransactionManager manager,ObjectMapper json){this.db=db;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(5);new SecureRandom().nextBytes(cursorKey);}
    record Actor(String userId,String sessionHash){}
    static String hash(String v){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException();}}
    Actor authenticate(String authorization){
        if(authorization==null||!authorization.matches("Bearer [A-Za-z0-9_-]{43}"))throw new Problem(401,"unauthorized");
        String h=hash(authorization.substring(7));
        var rows=db.queryForList("SELECT user_id FROM app_session WHERE token_hash=? AND revoked_at IS NULL AND expires_at>UTC_TIMESTAMP(6)",h);
        if(rows.size()!=1)throw new Problem(401,"unauthorized");return new Actor(rows.getFirst().get("user_id").toString(),h);
    }
    void currentSession(Actor actor){if(db.queryForList("SELECT token_hash FROM app_session WHERE token_hash=? AND revoked_at IS NULL AND expires_at>UTC_TIMESTAMP(6) FOR UPDATE",actor.sessionHash()).size()!=1)throw new Problem(401,"unauthorized");}
    Map<String,Object> session(Actor a){return clean(db.queryForMap("SELECT user_id userId,expires_at expiresAt,UTC_TIMESTAMP(6) serverNow FROM app_session WHERE token_hash=?",a.sessionHash()));}
    List<Map<String,Object>> projects(Actor a){return db.queryForList("SELECT p.id,p.name,m.role FROM project p JOIN project_member m ON m.project_id=p.id WHERE m.user_id=? ORDER BY p.id",a.userId());}
    List<Map<String,Object>> members(Actor a,String p){role(a,p);return db.queryForList("SELECT u.id,u.display_name displayName,m.role FROM project_member m JOIN app_user u ON u.id=m.user_id WHERE m.project_id=? ORDER BY m.role,u.id",p);}
    static String uuid(String s){try{if(s==null||!UUID.fromString(s).toString().equals(s))throw Problem.bad();return s;}catch(IllegalArgumentException e){throw Problem.bad();}}
    String role(Actor a,String p){uuid(p);var rows=db.queryForList("SELECT role FROM project_member WHERE project_id=? AND user_id=?",p,a.userId());if(rows.isEmpty())throw new Problem(404,"not_found");return rows.getFirst().get("role").toString();}
    static Map<String,Object> clean(Map<String,Object> row){Map<String,Object> r=new LinkedHashMap<>();row.forEach((k,v)->{if(v instanceof Timestamp d)v=d.toInstant().toString();else if(v instanceof LocalDateTime d)v=d.toInstant(ZoneOffset.UTC).toString();else if(v instanceof java.sql.Date d)v=d.toString();r.put(k,v);});return r;}
    static final String COLUMNS="id,project_id projectId,creator_id creatorId,assignee_id assigneeId,title,description,status,due_date dueDate,archived_at archivedAt,version,created_at createdAt,updated_at updatedAt";
    Map<String,Object> find(String p,String id,boolean lock){uuid(id);var rows=db.queryForList("SELECT "+COLUMNS+" FROM task WHERE project_id=? AND id=?"+(lock?" FOR UPDATE":""),p,id);if(rows.isEmpty())throw new Problem(404,"not_found");var r=clean(rows.getFirst());String why=restoreReason(p,r);r.put("canRestore",why==null);r.put("restoreBlockedReason",why);return r;}
    Map<String,Object> get(Actor a,String p,String id){role(a,p);return restoreView(a,p,find(p,id,false));}
    static void fields(JsonNode n,Set<String> allowed){if(n==null||!n.isObject())throw Problem.bad();n.fieldNames().forEachRemaining(k->{if(!allowed.contains(k))throw Problem.bad();});}
    static String text(JsonNode n,String name,int max,boolean empty){JsonNode v=n.get(name);if(v==null||!v.isTextual())throw Problem.bad();String s=v.textValue().trim();if((!empty&&s.isEmpty())||s.codePointCount(0,s.length())>max)throw Problem.bad();return s;}
    static String assignee(JsonNode n){JsonNode a=n.get("assigneeId");if(a==null||a.isNull())return null;if(!a.isTextual())throw Problem.bad();return uuid(a.textValue());}
    static LocalDate date(JsonNode n){JsonNode d=n.get("dueDate");if(d==null||d.isNull())return null;try{if(!d.isTextual())throw Problem.bad();LocalDate result=LocalDate.parse(d.textValue());if(!result.toString().equals(d.textValue())||result.getYear()<1000||result.getYear()>9999)throw Problem.bad();return result;}catch(Exception e){throw Problem.bad();}}
    void validAssignee(String p,String user){if(user!=null&&db.queryForObject("SELECT COUNT(*) FROM project_member WHERE project_id=? AND user_id=?",Integer.class,p,user)!=1)throw new Problem(409,"assignee_not_member");}
    void event(Actor a,String p,String id,String kind,String before,String after,long version){db.update("INSERT INTO task_event(id,project_id,task_id,actor_id,kind,from_status,to_status,task_version,occurred_at) VALUES(?,?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",UUID.randomUUID().toString(),p,id,a.userId(),kind,before,after,version);}
    <T> T write(java.util.function.Supplier<T> action){try{return tx.execute(s->DemoTaskRequests.run(this,action));}catch(CannotCreateTransactionException e){throw new Problem(503,"database_unavailable");}catch(TransactionException e){throw new Problem(503,"outcome_unknown");}}
    Map<String,Object> create(Actor a,String p,JsonNode n){fields(n,Set.of("title","description","assigneeId","dueDate"));String title=text(n,"title",120,false);String desc=n.has("description")?text(n,"description",2000,true):"";String target=assignee(n);LocalDate date=date(n);
        return write(()->{currentSession(a);String role=writeRole(a,p);if(!role.equals("ADMIN")&&!a.userId().equals(target))throw new Problem(403,"forbidden");validAssignee(p,target);String id=UUID.randomUUID().toString();db.update("INSERT INTO task(id,project_id,creator_id,assignee_id,title,description,status,due_date,version,created_at,updated_at) VALUES(?,?,?,?,?,?,'TODO',?,1,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))",id,p,a.userId(),target,title,desc,date);event(a,p,id,"CREATED",null,"TODO",1);return find(p,id,false);});
    }
    static long match(String h){if(h==null)throw new Problem(428,"precondition_required");if(!h.matches("\"v[1-9][0-9]{0,17}\""))throw Problem.bad();try{return Long.parseLong(h.substring(2,h.length()-1));}catch(Exception e){throw Problem.bad();}}
    Map<String,Object> change(Actor a,String p,String id,String header,JsonNode n,String operation){
        long expected=match(header);
        if(operation.equals("PATCH")){fields(n,Set.of("title","description","assigneeId","dueDate"));if(n.isEmpty())throw Problem.bad();}
        if(operation.equals("TRANSITION"))fields(n,Set.of("toStatus"));
        return write(()->{
            currentSession(a);String role=writeRole(a,p);Map<String,Object> row=find(p,id,true);
            if(!role.equals("ADMIN")&&(!a.userId().equals(row.get("assigneeId"))||operation.equals("ARCHIVE")||(operation.equals("PATCH")&&n.has("assigneeId"))))throw new Problem(403,"forbidden");
            long version=((Number)row.get("version")).longValue();if(version!=expected)throw new Problem(412,"version_conflict");
            if(row.get("archivedAt")!=null){if(operation.equals("ARCHIVE"))return row;throw new Problem(409,"task_archived");}
            String oldStatus=row.get("status").toString(),newStatus=oldStatus;
            if(operation.equals("TRANSITION")){
                newStatus=text(n,"toStatus",20,false);if(!Set.of("TODO","IN_PROGRESS","DONE").contains(newStatus))throw Problem.bad();
                if(oldStatus.equals(newStatus))return row;
                boolean normal=(oldStatus.equals("TODO")&&newStatus.equals("IN_PROGRESS"))||(oldStatus.equals("IN_PROGRESS")&&Set.of("TODO","DONE").contains(newStatus));
                boolean reopen=oldStatus.equals("DONE")&&newStatus.equals("IN_PROGRESS");
                if(reopen&&!role.equals("ADMIN"))throw new Problem(403,"forbidden");if(!normal&&!reopen)throw new Problem(409,"invalid_transition");
            }

            if(operation.equals("PATCH")){
                String title=n.has("title")?text(n,"title",120,false):row.get("title").toString();String desc=n.has("description")?text(n,"description",2000,true):row.get("description").toString();String target=n.has("assigneeId")?assignee(n):(String)row.get("assigneeId");validAssignee(p,target);LocalDate due=n.has("dueDate")?date(n):(row.get("dueDate")==null?null:LocalDate.parse(row.get("dueDate").toString()));
                db.update("UPDATE task SET title=?,description=?,assignee_id=?,due_date=?,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?",title,desc,target,due,id);
            }else if(operation.equals("TRANSITION"))db.update("UPDATE task SET status=?,version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?",newStatus,id);
            else db.update("UPDATE task SET archived_at=UTC_TIMESTAMP(6),version=version+1,updated_at=UTC_TIMESTAMP(6) WHERE id=?",id);
            event(a,p,id,operation,oldStatus,newStatus,version+1);return find(p,id,false);
        });
    }
    String sign(String body){try{Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(cursorKey,"HmacSHA256"));return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException();}}
    String cursor(String context,Map<String,Object> last,String time){String b=Base64.getUrlEncoder().withoutPadding().encodeToString((hash(context)+"|"+last.get(time)+"|"+last.get("id")).getBytes(StandardCharsets.UTF_8));return b+"."+sign(b);}
    String[] decode(String value,String context){try{if(value.length()>600)throw Problem.bad();String[] parts=value.split("\\.");if(parts.length!=2||!MessageDigest.isEqual(parts[1].getBytes(StandardCharsets.UTF_8),sign(parts[0]).getBytes(StandardCharsets.UTF_8)))throw Problem.bad();String[] data=new String(Base64.getUrlDecoder().decode(parts[0]),StandardCharsets.UTF_8).split("\\|");if(data.length!=3||!data[0].equals(hash(context)))throw Problem.bad();Instant.parse(data[1]);uuid(data[2]);return data;}catch(Exception e){throw Problem.bad();}}
    Map<String,Object> list(Actor a,String p,String id,Map<String,String> query){
        role(a,p);boolean events=id!=null;if(events)find(p,id,false);
        Set<String> allowed=events?Set.of("limit","cursor"):Set.of("status","assigneeId","archived","dueBefore","limit","cursor");if(!allowed.containsAll(query.keySet()))throw Problem.bad();
        int limit=20;try{if(query.containsKey("limit"))limit=Integer.parseInt(query.get("limit"));}catch(Exception e){throw Problem.bad();}if(limit<1||limit>50)throw Problem.bad();
        var args=new ArrayList<Object>();args.add(p);String where="project_id=?";
        if(events){where+=" AND task_id=?";args.add(id);}else{
            String archived=query.getOrDefault("archived","false");if(!Set.of("true","false").contains(archived))throw Problem.bad();where+=" AND archived_at IS "+(archived.equals("true")?"NOT NULL":"NULL");
            if(query.containsKey("status")){String status=query.get("status");if(!Set.of("TODO","IN_PROGRESS","DONE").contains(status))throw Problem.bad();where+=" AND status=?";args.add(status);}
            if(query.containsKey("assigneeId")){where+=" AND assignee_id=?";args.add(uuid(query.get("assigneeId")));}
            if(query.containsKey("dueBefore")){try{String s=query.get("dueBefore");LocalDate d=LocalDate.parse(s);if(!d.toString().equals(s)||d.getYear()<1000||d.getYear()>9999)throw Problem.bad();where+=" AND due_date<?";args.add(d);}catch(Exception e){throw Problem.bad();}}
        }
        String time=events?"occurredAt":"createdAt",col=events?"occurred_at":"created_at";
        Map<String,String> filters=new TreeMap<>(query);filters.remove("cursor");String context=p+":"+id+":"+filters;
        if(query.containsKey("cursor")){String[] c=decode(query.get("cursor"),context);where+=" AND ("+col+"<? OR ("+col+"=? AND id<?))";Timestamp timestamp=Timestamp.from(Instant.parse(c[1]));args.add(timestamp);args.add(timestamp);args.add(c[2]);}
        args.add(limit+1);
        String columns=events?"id,project_id projectId,task_id taskId,actor_id actorId,kind,from_status fromStatus,to_status toStatus,task_version taskVersion,occurred_at occurredAt":COLUMNS;
        var rows=db.queryForList("SELECT "+columns+" FROM "+(events?"task_event":"task")+" WHERE "+where+" ORDER BY "+col+" DESC,id DESC LIMIT ?",args.toArray()).stream().map(TaskService::clean).toList();
        boolean more=rows.size()>limit;var items=rows.subList(0,Math.min(rows.size(),limit));if(!events)items.forEach(r->restoreView(a,p,r));Map<String,Object> result=new LinkedHashMap<>();result.put("items",items);result.put("nextCursor",more?cursor(context,items.getLast(),time):null);return result;
    }
    boolean ready(){try{return txReadReady();}catch(Exception e){return false;}}
    boolean txReadReady(){return Boolean.TRUE.equals(db.query("SELECT 1, (SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IN('001','002','003','004')) n, (SELECT COUNT(*) FROM flyway_schema_history WHERE version IS NOT NULL) total",rs->rs.next()&&rs.getInt(1)==1&&rs.getInt(2)==4&&rs.getInt(3)==4));}

    String writeRole(Actor a,String p){uuid(p);var rows=db.queryForList("SELECT role FROM project_member WHERE project_id=? AND user_id=? FOR UPDATE",p,a.userId());if(rows.size()!=1)throw new Problem(404,"not_found");return rows.getFirst().get("role").toString();}
    Map<String,Object> deletionPreview(Actor a,String p,String id){if(!role(a,p).equals("ADMIN"))throw new Problem(403,"forbidden");var r=find(p,id,false);Map<String,Object> m=new LinkedHashMap<>();m.put("id",id);m.put("version",r.get("version"));m.put("canDelete",r.get("archivedAt")!=null);m.put("blockedReason",r.get("archivedAt")==null?"not_archived":null);m.put("deleteCounts",Map.of("tasks",1,"events",db.queryForObject("SELECT COUNT(*) FROM task_event WHERE project_id=? AND task_id=?",Long.class,p,id)));m.put("retainedMovementCount",0);m.put("minimalReceiptRetained",true);return m;}
    Map<String,Object> purge(Actor a,String p,String id,String h,String key){
      uuid(id);uuid(key);long expected=match(h);String request=hash(p+"\n"+id+"\n"+h);
      return write(()->{currentSession(a);if(!writeRole(a,p).equals("ADMIN"))throw new Problem(403,"forbidden");
       var replay=db.queryForList("SELECT task_id,request_sha,deleted_events FROM task_deletion WHERE project_id=? AND actor_id=? AND request_key=?",p,a.userId(),key);
       if(!replay.isEmpty()){var r=replay.getFirst();if(!request.equals(r.get("request_sha")))throw new Problem(409,"idempotency_conflict");return Map.of("id",id,"deleted",true,"deletedEvents",r.get("deleted_events"));}
       if(db.queryForObject("SELECT COUNT(*) FROM task_deletion WHERE project_id=? AND task_id=?",Integer.class,p,id)>0)throw new Problem(410,"already_deleted");
       var r=find(p,id,true);if(((Number)r.get("version")).longValue()!=expected)throw new Problem(412,"version_conflict");if(r.get("archivedAt")==null)throw new Problem(409,"not_archived");
       db.update("UPDATE task_restore_request SET response_json=?,response_status=410,etag=NULL WHERE project_id=? AND task_id=?","{\"id\":\""+id+"\",\"deleted\":true}",p,id);
       DemoTaskRequests.scrub(this,p,id);int events=db.update("DELETE FROM task_event WHERE project_id=? AND task_id=?",p,id);int tasks=db.update("DELETE FROM task WHERE project_id=? AND id=?",p,id);if(tasks!=1)throw new IllegalStateException("delete_count");
       db.update("INSERT INTO task_deletion VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",p,id,a.userId(),key,request,expected,events);return Map.of("id",id,"deleted",true,"deletedEvents",events);
      });
    }


 String restoreReason(String p,Map<String,Object> r){if(r.get("archivedAt")==null)return"not_archived";if(r.get("assigneeId")!=null&&db.queryForObject("SELECT COUNT(*) FROM project_member WHERE project_id=? AND user_id=?",Long.class,p,r.get("assigneeId"))!=1)return"assignee_not_member";return null;}
 Map<String,Object> restoreView(Actor a,String p,Map<String,Object> r){String why=role(a,p).equals("ADMIN")?restoreReason(p,r):"forbidden";r.put("canRestore",why==null);r.put("restoreBlockedReason",why);return r;}
 record RestoreReply(int status,Map<String,Object> body,String etag,boolean replay){}
 RestoreReply restore(Actor a,String p,String id,String h,String key,JsonNode b){
  uuid(id);uuid(key);fields(b,Set.of());String request=hash(p+"\n"+id+"\n"+Objects.toString(h,"")+"\n{}");
  return write(()->{currentSession(a);if(!writeRole(a,p).equals("ADMIN"))throw new Problem(403,"forbidden");
   var previous=db.queryForList("SELECT request_sha,response_json,response_status,etag FROM task_restore_request WHERE project_id=? AND actor_id=? AND request_key=?",p,a.userId(),key);
   if(!previous.isEmpty()){var old=previous.getFirst();if(!request.equals(old.get("request_sha")))throw new Problem(409,"idempotency_conflict");try{return new RestoreReply(((Number)old.get("response_status")).intValue(),json.readValue(old.get("response_json").toString(),LinkedHashMap.class),(String)old.get("etag"),true);}catch(Exception e){throw new IllegalStateException("stored_reply_invalid");}}
   var r=find(p,id,true);if(((Number)r.get("version")).longValue()!=match(h))throw new Problem(412,"version_conflict");String why=restoreReason(p,r);if(why!=null)throw new Problem(409,why);
   if(r.get("assigneeId")!=null&&db.queryForList("SELECT user_id FROM project_member WHERE project_id=? AND user_id=? FOR UPDATE",p,r.get("assigneeId")).size()!=1)throw new Problem(409,"assignee_not_member");
   long v=((Number)r.get("version")).longValue()+1;db.update("UPDATE task SET archived_at=NULL,version=?,updated_at=UTC_TIMESTAMP(6) WHERE project_id=? AND id=?",v,p,id);event(a,p,id,"RESTORED",r.get("status").toString(),r.get("status").toString(),v);var result=restoreView(a,p,find(p,id,false));String etag="\"v"+v+"\"";
   try{db.update("INSERT INTO task_restore_request VALUES(?,?,?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",p,a.userId(),key,id,request,json.writeValueAsString(result),200,etag,v);}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("reply_encoding");}return new RestoreReply(200,result,etag,false);
  });
 }

}
