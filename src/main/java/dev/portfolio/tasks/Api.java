package dev.portfolio.tasks;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.concurrent.*;

@RestController
class Api {
    final TaskService service;
    final ThreadPoolExecutor readiness=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new SynchronousQueue<>(),r->{Thread t=new Thread(r,"readiness");t.setDaemon(true);return t;});
    Api(TaskService service){this.service=service;}
    TaskService.Actor actor(HttpServletRequest r){return (TaskService.Actor)r.getAttribute("actor");}
    @GetMapping("/health/live") ResponseEntity<Void> live(){return ResponseEntity.ok().build();}
    @GetMapping("/health/ready") ResponseEntity<Void> ready(){boolean result=false;Future<Boolean> f=null;try{f=readiness.submit(service::ready);result=f.get(1800,TimeUnit.MILLISECONDS);}catch(Exception ignored){}finally{if(f!=null&&!f.isDone())f.cancel(true);}return ResponseEntity.status(result?200:503).build();}
    @GetMapping("/api/v1/session") Object session(HttpServletRequest r){return service.session(actor(r));}
    @GetMapping("/api/v1/projects") Object projects(HttpServletRequest r){return Map.of("items",service.projects(actor(r)));}
    @GetMapping("/api/v1/projects/{p}/members") Object members(HttpServletRequest r,@PathVariable String p){return Map.of("items",service.members(actor(r),p));}
    @GetMapping("/api/v1/projects/{p}/tasks") Object list(HttpServletRequest r,@PathVariable String p,@RequestParam Map<String,String> q){return service.list(actor(r),p,null,q);}
    ResponseEntity<?> task(Map<String,Object> row,int status,String location){var b=ResponseEntity.status(status).eTag("v"+row.get("version")).header("Idempotency-Replayed",DemoService.REPLAYED.get().toString());if(location!=null)b.header("Location",location);return b.body(row);}
    @PostMapping("/api/v1/projects/{p}/tasks") Object create(HttpServletRequest r,@PathVariable String p,@RequestBody JsonNode n){Map<String,Object> row=service.create(actor(r),p,n);return task(row,201,"/api/v1/projects/"+p+"/tasks/"+row.get("id"));}
    @GetMapping("/api/v1/projects/{p}/tasks/{id}") Object get(HttpServletRequest r,@PathVariable String p,@PathVariable String id){return task(service.get(actor(r),p,id),200,null);}
    @PatchMapping("/api/v1/projects/{p}/tasks/{id}") Object patch(HttpServletRequest r,@PathVariable String p,@PathVariable String id,@RequestBody JsonNode n,@RequestHeader(value="If-Match",required=false) String match){return task(service.change(actor(r),p,id,match,n,"PATCH"),200,null);}
    @PostMapping("/api/v1/projects/{p}/tasks/{id}/transitions") Object transition(HttpServletRequest r,@PathVariable String p,@PathVariable String id,@RequestBody JsonNode n,@RequestHeader(value="If-Match",required=false) String match){return task(service.change(actor(r),p,id,match,n,"TRANSITION"),200,null);}
    @PostMapping("/api/v1/projects/{p}/tasks/{id}/archive") Object archive(HttpServletRequest r,@PathVariable String p,@PathVariable String id,@RequestBody(required=false) String body,@RequestHeader(value="If-Match",required=false) String match){if(body!=null&&!body.isBlank())throw Problem.bad();return task(service.change(actor(r),p,id,match,null,"ARCHIVE"),200,null);}
    @GetMapping("/api/v1/projects/{p}/tasks/{id}/events") Object events(HttpServletRequest r,@PathVariable String p,@PathVariable String id,@RequestParam Map<String,String> q){return service.list(actor(r),p,id,q);}

    @GetMapping("/api/v1/projects/{p}/tasks/{id}/deletion-preview") Object deletionPreview(HttpServletRequest r,@PathVariable String p,@PathVariable String id){var m=service.deletionPreview(actor(r),p,id);return ResponseEntity.ok().eTag("v"+m.get("version")).body(m);}
    @DeleteMapping("/api/v1/projects/{p}/tasks/{id}") Object purge(HttpServletRequest r,@PathVariable String p,@PathVariable String id,@RequestHeader(value="If-Match",required=false)String h,@RequestHeader(value="Idempotency-Key",required=false)String key,@RequestBody(required=false)String body){if(body!=null&&!body.isBlank())throw Problem.bad();return service.purge(actor(r),p,id,h,key);}

@PostMapping("/api/v1/projects/{p}/tasks/{id}/restore") Object restore(HttpServletRequest r,@PathVariable String p,@PathVariable String id,@RequestBody JsonNode b,@RequestHeader(value="If-Match",required=false)String h,@RequestHeader(value="Idempotency-Key",required=false)String key){var x=service.restore(actor(r),p,id,h,key,b);var response=ResponseEntity.status(x.status()).header("Idempotency-Replayed",Boolean.toString(x.replay()));if(x.etag()!=null)response.eTag(x.etag());return response.body(x.body());}
}
