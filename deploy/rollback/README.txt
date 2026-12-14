Rollback SQL for CR-1, run with the psql that is inside the db container, e.g.
  docker compose --project-directory geofence-1.1.0 exec -T db psql -U geofence -d geofence < geofence-1.1.0/rollback/undo-V6.sql
Flyway history rows are removed too, so the step can be re-applied later.
