package com.glyphkit.gradle;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Runs real builds and reads what a desktop agent would receive. */
class RealBuildsTest {
    @TempDir Path folder;
    private final List<String> received = new CopyOnWriteArrayList<>();
    private HttpServer agent;

    @BeforeEach void start() throws Exception {
        agent = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        agent.createContext("/v1/integrations/gradle", exchange -> {
            received.add(exchange.getRequestHeaders().getFirst("Authorization") + " " + new String(exchange.getRequestBody().readAllBytes()));
            exchange.sendResponseHeaders(200, 2); exchange.getResponseBody().write("{}".getBytes()); exchange.close();
        });
        agent.start();
        write("home/token", "abc");
        write("settings.gradle", "plugins { id 'com.glyphkit' }\nrootProject.name = 'sample'");
        write("build.gradle", "plugins { id 'java' }");
        write("src/main/java/A.java", "class A {}");
    }
    @AfterEach void stop() { agent.stop(0); }

    private void write(String name, String text) throws Exception { Path file = folder.resolve(name); Files.createDirectories(file.getParent()); Files.writeString(file, text); }

    private String build(boolean succeeds, String... arguments) {
        received.clear();
        Map<String, String> environment = new HashMap<>(System.getenv());
        environment.put("GLYPHKIT_HOME", folder.resolve("home").toString());
        environment.put("GLYPHKIT_PORT", String.valueOf(agent.getAddress().getPort()));
        GradleRunner runner = GradleRunner.create().withProjectDir(folder.toFile()).withPluginClasspath().withEnvironment(environment).withArguments(arguments);
        String output = succeeds ? runner.build().getOutput() : runner.buildAndFail().getOutput();
        assertFalse(output.contains("glyphkit"), output);
        return output;
    }
    private void ends(String... parts) {
        assertEquals(2, received.size(), received.toString());
        assertTrue(received.get(0).startsWith("Bearer abc ") && received.get(0).contains("\"event\":\"started\""), received.toString());
        for (String part : parts) assertTrue(received.get(1).contains(part), part + " in " + received);
    }

    @Test void everyKindOfEnding() throws Exception {
        build(true, "classes", "--configuration-cache"); ends("\"event\":\"succeeded\"", "\"startedBy\":\"terminal\"");
        assertTrue(build(true, "classes", "--configuration-cache").contains("Reusing configuration cache")); ends("\"event\":\"succeeded\"");
        write("src/main/java/A.java", "class A { hunter2 }");
        build(false, "classes", "--configuration-cache"); ends("\"event\":\"failed\"", "\"failureType\":\"COMPILATION\"", "\"failedTask\":\"compileJava\"");
        assertFalse(received.toString().contains("hunter2"));
        write("build.gradle", "plugins { id 'java' }\ndependencies { implementation 'no.such:thing:1' }"); write("src/main/java/A.java", "class A {}");
        build(false, "classes", "--offline"); ends("\"event\":\"failed\"", "\"failureType\":\"DEPENDENCY\"");
        agent.stop(0); build(false, "classes", "--offline");
    }

    @Test void testsAreCounted() throws Exception {
        String jars = System.getProperty("java.class.path").lines().flatMap(path -> Arrays.stream(path.split(java.io.File.pathSeparator))).filter(path -> path.contains("junit") || path.contains("opentest4j") || path.contains("apiguardian")).map(path -> "'" + path + "'").reduce((a, b) -> a + "," + b).orElseThrow();
        write("build.gradle", "plugins { id 'java' }\ndependencies { testImplementation files(" + jars + ") }\ntest { useJUnitPlatform() }");
        write("src/test/java/T.java", "import org.junit.jupiter.api.*; class T { @Test void a() {} @Test void b() {} @Test void c() { Assertions.fail(\"x\"); } @Disabled @Test void d() {} }");
        build(false, "test", "--configuration-cache"); ends("\"failureType\":\"TEST\"", "\"failedTask\":\"test\"", "\"testsPassed\":2", "\"testsFailed\":1", "\"testsSkipped\":1");
    }
}
