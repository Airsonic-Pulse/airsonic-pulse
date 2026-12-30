# Requirements

## Java

- 13.x requires Java 21. The project is built and tested on Java 21. A JRE is enough.
- Java 17 and older are not supported since 13.0.0.
- Java 25 is not supported yet.

The Docker image bundles its own Java runtime.

## Servlet container

Airsonic-Pulse does not need a servlet container. The WAR contains its own Tomcat 10.1 and starts on its own, as described in the [installation guides](./README.md). This is the setup the project tests, and the Docker image runs the same way.

The WAR can also be deployed to a servlet container you run yourself:

| Container | Status |
|---|---|
| Tomcat 10.1 | Expected to work. It is the same Tomcat line the WAR contains. Not covered by the automated tests. |
| Tomcat 11 | Reported to work with Java 21 by a user. Not tested by the project. |
| Tomcat 10.0 and older | Not supported. |
| Other containers | Not tested. |
