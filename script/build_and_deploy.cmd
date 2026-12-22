cd /d c:\Users\piotr\IdeaProjects\diabetes-calculator
call .\gradlew.bat "-Dorg.gradle.java.home=c:\Users\piotr\.jdks\corretto-17.0.13" clean
call  .\gradlew.bat "-Dorg.gradle.java.home=c:\Users\piotr\.jdks\corretto-17.0.13" war
rem Copied over SSH (the T: drive mapping is slow and can fail): upload under a temporary name, then rename on the
rem server, so Tomcat never deploys a half-copied WAR.
scp .\build\libs\diabetes-calculator-0.0.1-SNAPSHOT-plain.war "mini-pc:C:/Users/User/server/apache-tomcat-10.1.28/webapps/diabetes-calculator.war.upload" || exit /b 1
ssh mini-pc "move /y C:\Users\User\server\apache-tomcat-10.1.28\webapps\diabetes-calculator.war.upload C:\Users\User\server\apache-tomcat-10.1.28\webapps\diabetes-calculator.war" || exit /b 1
