package dev.portfolio.tasks;

import java.net.URI;
import java.util.*;

final class Guard {
    static String env(String name){String s=RuntimeConfig.value(name);if(s==null||s.isBlank())throw new IllegalStateException("sandbox_configuration_required");return s;}
    static void check(){if(RuntimeConfig.container()){RuntimeConfig.checkContainer();return;}
        if(!"isolated-synthetic".equals(env("TM_SANDBOX")))throw new IllegalStateException("sandbox_only");
        String url=env("TM_DB_URL");
        if(!url.startsWith("jdbc:mysql://"))throw new IllegalStateException("sandbox_only");
        URI u=URI.create(url.substring(5));
        if(!"127.0.0.1".equals(u.getHost()) || u.getPort()!=3381 || !"/tm_sandbox".equals(u.getPath()))throw new IllegalStateException("sandbox_only");
        Map<String,String> q=new HashMap<>();for(String pair:u.getRawQuery().split("&")){String[] p=pair.split("=",2);if(p.length!=2||q.put(p[0],p[1])!=null)throw new IllegalStateException("sandbox_only");}
        if(!"VERIFY_IDENTITY".equals(q.get("sslMode"))||!"false".equals(q.get("allowPublicKeyRetrieval"))||!"UTC".equals(q.get("connectionTimeZone")))throw new IllegalStateException("verified_tls_required");
        if(RuntimeConfig.value("TM_HTTP_PORT")!=null&&!"3380".equals(RuntimeConfig.value("TM_HTTP_PORT")))throw new IllegalStateException("fixed_loopback_port");
    }
}
