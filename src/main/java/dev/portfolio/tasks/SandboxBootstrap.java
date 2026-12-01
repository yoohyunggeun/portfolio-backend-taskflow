package dev.portfolio.tasks;

import org.flywaydb.core.Flyway;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;

final class SandboxBootstrap {
    static final String P1="10000000-0000-4000-8000-000000000001",P2="10000000-0000-4000-8000-000000000002";
    static final String U1="20000000-0000-4000-8000-000000000001",U2="20000000-0000-4000-8000-000000000002",U3="20000000-0000-4000-8000-000000000003";
    static String random(){byte[] b=new byte[32];new SecureRandom().nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    static void run()throws Exception{
        String url=Guard.env("TM_DB_URL"),root=Guard.env("TM_ROOT_PASSWORD"),password=Guard.env("TM_DB_PASSWORD");
        String noSchema=url.replace("/tm_sandbox?","/?");
        try(Connection c=DriverManager.getConnection(noSchema,"root","")){c.createStatement().execute("CREATE DATABASE tm_sandbox CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs");}
        // New local datadir only. Separate explicit migration stage, never application startup.
        Flyway.configure().dataSource(url,"root","").locations("classpath:db/migration").target("004").load().migrate();
        Map<String,Object> sessions=new LinkedHashMap<>();
        try(Connection c=DriverManager.getConnection(url,"root","")){
            c.setAutoCommit(false);
            try(var s=c.createStatement()){
                s.execute("INSERT INTO app_user VALUES('"+U1+"','Synthetic Admin A'),('"+U2+"','Synthetic Member A / Admin B'),('"+U3+"','Synthetic Member B')");
                s.execute("INSERT INTO project VALUES('"+P1+"','Synthetic Project A',UTC_TIMESTAMP(6)),('"+P2+"','Synthetic Project B',UTC_TIMESTAMP(6))");
                s.execute("INSERT INTO project_member VALUES('"+P1+"','"+U1+"','ADMIN'),('"+P1+"','"+U2+"','MEMBER'),('"+P2+"','"+U2+"','ADMIN'),('"+P2+"','"+U3+"','MEMBER')");
            }
            String[] names={"adminA","memberAAdminB","memberB","expired","revoked"};String[] users={U1,U2,U3,U1,U1};
            for(int i=0;i<names.length;i++){String token=random();try(var s=c.prepareStatement("INSERT INTO app_session VALUES(?,?,TIMESTAMPADD(HOUR,?,UTC_TIMESTAMP(6)),?)")){s.setString(1,TaskService.hash(token));s.setString(2,users[i]);s.setInt(3,i==3?-1:1);s.setTimestamp(4,i==4?Timestamp.from(java.time.Instant.now()):null);s.executeUpdate();}sessions.put(names[i],token);}
            c.commit();
            if(!password.matches("[A-Za-z0-9_-]{43}")||!root.matches("[A-Za-z0-9_-]{43}"))throw new IllegalStateException("invalid_generated_secret");
            try(var s=c.createStatement()){
                s.execute("CREATE USER 'tm_runtime'@'localhost' IDENTIFIED BY '"+password+"'");
                for(String table:List.of("app_user","project","project_member","app_session","flyway_schema_history"))s.execute("GRANT SELECT ON tm_sandbox."+table+" TO 'tm_runtime'@'localhost'");
                s.execute("GRANT SELECT,INSERT ON tm_sandbox.task TO 'tm_runtime'@'localhost'");
                s.execute("GRANT UPDATE(title,description,assignee_id,status,due_date,archived_at,version,updated_at) ON tm_sandbox.task TO 'tm_runtime'@'localhost'");
                s.execute("GRANT SELECT,INSERT ON tm_sandbox.task_event TO 'tm_runtime'@'localhost'");
                s.execute("GRANT UPDATE(token_hash) ON tm_sandbox.app_session TO 'tm_runtime'@'localhost'");
                s.execute("GRANT UPDATE(role) ON tm_sandbox.project_member TO 'tm_runtime'@'localhost'");
                s.execute("GRANT DELETE ON tm_sandbox.task TO 'tm_runtime'@'localhost'");
                s.execute("GRANT DELETE ON tm_sandbox.task_event TO 'tm_runtime'@'localhost'");
                s.execute("GRANT SELECT,INSERT ON tm_sandbox.task_deletion TO 'tm_runtime'@'localhost'");
                s.execute("GRANT SELECT,INSERT ON tm_sandbox.task_restore_request TO 'tm_runtime'@'localhost'");s.execute("GRANT UPDATE(response_json,response_status,etag) ON tm_sandbox.task_restore_request TO 'tm_runtime'@'localhost'");
                s.execute("GRANT SELECT,UPDATE(last_seen_at) ON tm_sandbox.demo_space TO 'tm_runtime'@'localhost'");s.execute("GRANT SELECT,INSERT,UPDATE ON tm_sandbox.demo_request TO 'tm_runtime'@'localhost'");
                s.execute("ALTER USER 'root'@'localhost' IDENTIFIED BY '"+root+"'");
            }
        }
        Path privateFile=Path.of(Guard.env("TM_DESCRIPTOR"));
        Map<String,Object> descriptor=new LinkedHashMap<>();descriptor.put("syntheticOnly",true);descriptor.put("apiUrl","http://127.0.0.1:3380");descriptor.put("projectA",P1);descriptor.put("projectB",P2);descriptor.put("adminAUser",U1);descriptor.put("memberAUser",U2);descriptor.put("memberBUser",U3);descriptor.put("sessions",sessions);descriptor.put("expiresAfterHours",1);descriptor.put("dbUrl",url);descriptor.put("dbRootPassword",root);descriptor.put("dbRuntimePassword",password);
        new ObjectMapper().writeValue(privateFile.toFile(),descriptor);
        System.out.println("SYNTHETIC_BOOTSTRAP_COMPLETE");
    }
}
