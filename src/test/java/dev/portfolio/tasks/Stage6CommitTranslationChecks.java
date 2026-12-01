package dev.portfolio.tasks;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import javax.sql.DataSource;
import java.sql.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Isolated fixed-rehearsal DB only. The driver fault occurs after the real JDBC commit. */
public final class Stage6CommitTranslationChecks {
 static final List<String> checks=new ArrayList<>();
 static void ok(boolean value,String name){if(!value)throw new AssertionError(name);checks.add(name);}
 public static void main(String[] args)throws Exception{
  if(!"production-rehearsal-v1".equals(System.getenv("DEMO_RUN_MODE")))throw new IllegalStateException("fixed_rehearsal_only");
  String run=Stage6Fixture.run();DataSource runtime=Stage6Fixture.runtime();AtomicBoolean lose=new AtomicBoolean();
  DataSource fault=new AbstractDataSource(){
   Connection wrap(Connection delegate){return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,values)->{
    try{Object result=method.invoke(delegate,values);if(method.getName().equals("commit")&&lose.compareAndSet(true,false))throw new SQLRecoverableException("synthetic_post_commit_ack_loss","08007");return result;}
    catch(InvocationTargetException e){throw e.getCause();}
   });}
   public Connection getConnection()throws SQLException{return wrap(runtime.getConnection());}
   public Connection getConnection(String user,String password)throws SQLException{throw new SQLException("unexpected_credential_override");}
  };
  var main=new JdbcTemplate(fault);var manager=new JdbcTransactionManager(fault);
  String translated;
  var transaction=manager.getTransaction(new DefaultTransactionDefinition());main.queryForObject("SELECT 1",Integer.class);lose.set(true);
  try{manager.commit(transaction);throw new AssertionError("driver_commit_fault_not_translated");}
  catch(DataAccessException expected){translated=expected.getClass().getSimpleName();ok(true,"jdbc_transaction_manager_translates_real_post_commit_sql_recoverable_exception");}
  var json=new ObjectMapper();var demo=new DemoService(main,manager,json);demo.timer.shutdownNow();demo.timer.awaitTermination(3,TimeUnit.SECONDS);
  // Reuse only the fixed Taskflow domain helper. It creates a new owned tenant and records its IDs privately.
  Stage6DomainChecks.run=run;Stage6DomainChecks.main=main;Stage6DomainChecks.root=new JdbcTemplate(Stage6Fixture.admin());
  Stage6DomainChecks.demo=demo;Stage6DomainChecks.service=new TaskService(main,manager,json);
  Stage6DomainChecks.Space space=null;
  try{
   ok(demo.db.queryForObject("SELECT COUNT(*) FROM demo_space WHERE state<>'DELETED'",Long.class)==0,"no_preexisting_active_space");
   space=Stage6DomainChecks.open();String key=UUID.randomUUID().toString();lose.set(true);
   try{Stage6DomainChecks.create(space,"합성 커밋 응답 확인",key);throw new AssertionError("unknown_result_missing");}
   catch(Problem expected){ok(expected.status==503&&"outcome_unknown".equals(expected.code),"translated_commit_failure_is_outcome_unknown_503");}
   ok(Stage6DomainChecks.count("task","project_id",space.scope())==1,"real_commit_created_once");
   var replay=Stage6DomainChecks.create(space,"합성 커밋 응답 확인",key);
   ok(replay.get("id")!=null&&Stage6DomainChecks.count("task","project_id",space.scope())==1,"same_key_recovers_without_duplicate");
   ok(demo.db.queryForObject("SELECT write_attempts FROM demo_space WHERE id=?",Integer.class,space.id())==1,"same_key_attempt_charged_once");
  }finally{if(space!=null)Stage6DomainChecks.close(space);demo.stop();}
  var result=new LinkedHashMap<String,Object>();result.put("result","PASS");result.put("checks",checks.size());result.put("names",checks);result.put("managerClass",manager.getClass().getName());result.put("translatedException",translated);result.put("fault","SQLRecoverableException SQLSTATE 08007 after actual Connection.commit success");result.put("scope","new isolated Taskflow tenant only; not network exactly-once proof");result.put("operatingChanges",0);
  Files.writeString(Path.of("evidence/stage6-commit-translation.safe.json"),json.writeValueAsString(result));System.out.println(json.writeValueAsString(result));
 }
}
