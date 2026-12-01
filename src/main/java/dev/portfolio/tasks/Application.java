package dev.portfolio.tasks;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {
    public static void main(String[] args) throws Exception {
        if(RuntimeConfig.production()&&args.length==1&&args[0].equals("--production-migrate")){try{ProductionMigration.initialize();return;}catch(Exception failure){throw RuntimeConfig.fail();}}if(RuntimeConfig.production()&&args.length==1&&args[0].equals("--production-retire-old-epochs")){try{ProductionEpochTransition.run();return;}catch(Exception failure){throw RuntimeConfig.fail();}}Guard.check();if(RuntimeConfig.container()){try{if(args.length==1&&args[0].equals("--container-init")){ContainerFixture.initialize();return;}if(args.length!=0)throw new IllegalArgumentException("container_arguments_not_allowed");ContainerFixture.verify();}catch(Exception failure){throw RuntimeConfig.fail();}}
        if(args.length==1 && args[0].equals("--bootstrap")) { SandboxBootstrap.run(); return; }
        if(args.length==1 && args[0].equals("--migrate")) { org.flywaydb.core.Flyway.configure().dataSource(Guard.env("TM_DB_URL"),"root",Guard.env("TM_ROOT_PASSWORD")).locations("classpath:db/migration").target("004").load().migrate();return; }
        if(args.length!=0)throw new IllegalArgumentException("sandbox_arguments_not_allowed");
        RuntimeConfig.launch(Application.class,args);
    }
}
