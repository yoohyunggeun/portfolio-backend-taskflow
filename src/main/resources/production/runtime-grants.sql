-- Copied least-privilege grants from original Bootstrap and enable-demo-local; isolated network accounts only.
GRANT DELETE ON portfolio_demo_taskflow.task TO 'demo_taskflow_runtime'@'%';
GRANT DELETE ON portfolio_demo_taskflow.task_event TO 'demo_taskflow_runtime'@'%';
GRANT SELECT ON portfolio_demo_taskflow.app_session TO 'demo_taskflow_runtime'@'%';
GRANT SELECT ON portfolio_demo_taskflow.app_user TO 'demo_taskflow_runtime'@'%';
GRANT SELECT ON portfolio_demo_taskflow.flyway_schema_history TO 'demo_taskflow_runtime'@'%';
GRANT SELECT ON portfolio_demo_taskflow.project TO 'demo_taskflow_runtime'@'%';
GRANT SELECT ON portfolio_demo_taskflow.project_member TO 'demo_taskflow_runtime'@'%';
GRANT SELECT,INSERT ON portfolio_demo_taskflow.task TO 'demo_taskflow_runtime'@'%';
GRANT SELECT,INSERT ON portfolio_demo_taskflow.task_deletion TO 'demo_taskflow_runtime'@'%';
GRANT SELECT,INSERT ON portfolio_demo_taskflow.task_event TO 'demo_taskflow_runtime'@'%';
GRANT SELECT,INSERT ON portfolio_demo_taskflow.task_restore_request TO 'demo_taskflow_runtime'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.app_session TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.app_user TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.project TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.project_member TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.task TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.task_deletion TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.task_event TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,DELETE ON portfolio_demo_taskflow.task_restore_request TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,UPDATE ON portfolio_demo_taskflow.demo_request TO 'demo_taskflow_runtime'@'%';
GRANT SELECT,INSERT,UPDATE,DELETE ON portfolio_demo_taskflow.demo_actor TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,UPDATE,DELETE ON portfolio_demo_taskflow.demo_control TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,UPDATE,DELETE ON portfolio_demo_taskflow.demo_lease TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,UPDATE,DELETE ON portfolio_demo_taskflow.demo_request TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,INSERT,UPDATE,DELETE ON portfolio_demo_taskflow.demo_space TO 'demo_taskflow_maintenance'@'%';
GRANT SELECT,UPDATE(last_seen_at) ON portfolio_demo_taskflow.demo_space TO 'demo_taskflow_runtime'@'%';
GRANT UPDATE(response_json,response_status,etag) ON portfolio_demo_taskflow.task_restore_request TO 'demo_taskflow_runtime'@'%';
GRANT UPDATE(role) ON portfolio_demo_taskflow.project_member TO 'demo_taskflow_runtime'@'%';
GRANT UPDATE(title,description,assignee_id,status,due_date,archived_at,version,updated_at) ON portfolio_demo_taskflow.task TO 'demo_taskflow_runtime'@'%';
GRANT UPDATE(token_hash) ON portfolio_demo_taskflow.app_session TO 'demo_taskflow_runtime'@'%';

GRANT SELECT,INSERT,UPDATE ON portfolio_demo_taskflow.demo_bootstrap TO 'demo_taskflow_maintenance'@'%';

GRANT SELECT ON portfolio_demo_taskflow.demo_instance_guard TO 'demo_taskflow_runtime'@'%';
GRANT SELECT ON portfolio_demo_taskflow.demo_instance_guard TO 'demo_taskflow_maintenance'@'%';
GRANT DELETE ON portfolio_demo_taskflow.demo_bootstrap TO 'demo_taskflow_maintenance'@'%';
GRANT UPDATE(state) ON portfolio_demo_taskflow.demo_instance_guard TO 'demo_taskflow_maintenance'@'%';
