# 2. Constraints

- Java 17, Spring Boot 3.3, packaged as a WAR and deployed to an external Tomcat 10.1 (`script/build_and_deploy.cmd`).
- PostgreSQL. The schema is managed by Hibernate `ddl-auto: update`.
- Nightscout is the source of truth for food items, the therapy profile and pump status.
- Exact version of Nightscout source code which is used in production is located in `cgm-remote-monitor` directory. It
  is
  a sibling directory of this project.
- The domain language is Polish. User-facing messages and the query grammar are Polish.
- Used in production source code of AndroidAPS is located in `c:
  \Users\piotr\projects\AndroidAPS` directory. It is a sibling directory of this project.

