@echo off
setlocal
set "BASEDIR=%~dp0"
if not defined JAVA_HOME (
  set "JAVACMD=java"
) else (
  set "JAVACMD=%JAVA_HOME%\bin\java.exe"
)
set "WRAPPER_JAR=%BASEDIR%.mvn\wrapper\maven-wrapper.jar"
if not exist "%WRAPPER_JAR%" (
  echo Maven Wrapper bootstrap JAR is missing: %WRAPPER_JAR% 1>&2
  exit /b 1
)
"%JAVACMD%" -classpath "%WRAPPER_JAR%" "-Dmaven.multiModuleProjectDirectory=%BASEDIR%." org.apache.maven.wrapper.MavenWrapperMain %*
exit /b %ERRORLEVEL%
