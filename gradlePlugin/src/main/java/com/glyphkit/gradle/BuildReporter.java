package com.glyphkit.gradle;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.gradle.api.provider.Property;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;
import org.gradle.tooling.events.FinishEvent;
import org.gradle.tooling.events.OperationCompletionListener;
import org.gradle.tooling.events.task.TaskFinishEvent;
import org.gradle.tooling.events.task.TaskSuccessResult;

/** Lives for one build. A problem in here must never become a problem of the build. */
public abstract class BuildReporter implements BuildService<BuildReporter.Parameters>, OperationCompletionListener {
    public interface Parameters extends BuildServiceParameters {
        Property<String> getRoot();
        Property<String> getStartedBy();
    }

    private static final Pattern COUNT = Pattern.compile("\\b(tests|skipped|failures|errors)=\"(\\d+)\"");
    private final String id = UUID.randomUUID().toString();
    private final long startedAt;
    private final AtomicInteger tasks = new AtomicInteger();
    /** Tasks that did something, unlike those that were up to date. */
    private final Set<String> ran = ConcurrentHashMap.newKeySet();

    public BuildReporter() {
        long configuring = GlyphKitPlugin.configuringSince;
        GlyphKitPlugin.configuringSince = 0;
        startedAt = configuring > 0 ? configuring : System.currentTimeMillis();
        send("\"event\":\"started\"");
    }

    @Override
    public void onFinish(FinishEvent event) {
        if (!(event instanceof TaskFinishEvent)) return;
        tasks.incrementAndGet();
        boolean skipped = event.getResult() instanceof TaskSuccessResult && (((TaskSuccessResult) event.getResult()).isUpToDate() || ((TaskSuccessResult) event.getResult()).isFromCache());
        if (!skipped) ran.add(((TaskFinishEvent) event).getDescriptor().getTaskPath());
    }

    void end(String failure, Map<String, String> testResults) {
        long passed = 0, failed = 0, skipped = 0;
        for (Map.Entry<String, String> result : testResults.entrySet()) {
            if (!ran.contains(result.getKey())) continue;
            long[] counts = read(new File(result.getValue()));
            passed += counts[0]; failed += counts[1]; skipped += counts[2];
        }
        String[] parts = failure.split(" ", 2);
        String outcome = failure.isEmpty() ? "succeeded" : failure.equals("CANCELLED") ? "cancelled" : "failed";
        boolean installed = failure.isEmpty() && ran.stream().anyMatch(path -> path.matches(".*:install[A-Z]\\w*") && !path.endsWith("Dist"));
        StringBuilder body = new StringBuilder("\"event\":\"" + outcome + "\",\"durationMs\":" + (System.currentTimeMillis() - startedAt) + ",\"tasks\":" + tasks
            + ",\"testsPassed\":" + passed + ",\"testsFailed\":" + failed + ",\"testsSkipped\":" + skipped + ",\"installed\":" + installed);
        if (outcome.equals("failed")) {
            body.append(",\"failureType\":").append(quote(parts[0]));
            if (parts.length > 1) body.append(",\"failedTask\":").append(quote(parts[1]));
        }
        send(body.toString());
    }

    /** Passed, failed and skipped, from the heads of the result files. */
    private static long[] read(File directory) {
        long tests = 0, failed = 0, skipped = 0;
        File[] files = directory.listFiles((folder, name) -> name.endsWith(".xml"));
        for (File file : files == null ? new File[0] : files) {
            try (var in = Files.newInputStream(file.toPath())) {
                String head = new String(in.readNBytes(2048), StandardCharsets.UTF_8);
                int start = head.indexOf("<testsuite ");
                if (start < 0) continue;
                int end = head.indexOf('>', start);
                Matcher matcher = COUNT.matcher(end < 0 ? head.substring(start) : head.substring(start, end));
                while (matcher.find()) {
                    long value = Long.parseLong(matcher.group(2));
                    switch (matcher.group(1)) {
                        case "tests": tests += value; break;
                        case "skipped": skipped += value; break;
                        default: failed += value;
                    }
                }
            } catch (Exception ignored) {
                // One unreadable file only makes the count smaller.
            }
        }
        return new long[] {Math.max(0, tests - failed - skipped), failed, skipped};
    }

    private void send(String fields) {
        try {
            String home = System.getenv("GLYPHKIT_HOME");
            File token = new File(home != null ? home : System.getProperty("user.home") + "/.glyphkit", "token");
            if (!token.canRead()) return;
            String port = System.getenv("GLYPHKIT_PORT");
            HttpURLConnection connection = (HttpURLConnection) URI.create("http://127.0.0.1:" + (port != null ? port : "47600") + "/v1/integrations/gradle").toURL().openConnection(Proxy.NO_PROXY);
            connection.setConnectTimeout(300);
            connection.setReadTimeout(1500);
            connection.setDoOutput(true);
            connection.setRequestProperty("Authorization", "Bearer " + Files.readString(token.toPath()).trim());
            String body = "{\"build\":" + quote(id) + ",\"root\":" + quote(getParameters().getRoot().get()) + ",\"startedBy\":" + quote(getParameters().getStartedBy().get()) + "," + fields + "}";
            connection.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            connection.getResponseCode();
            connection.disconnect();
        } catch (Exception ignored) {
            // The desktop agent isn't running, and the build doesn't care.
        }
    }

    private static String quote(String text) {
        StringBuilder result = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') result.append('\\').append(c);
            else if (c < ' ') result.append(' ');
            else result.append(c);
        }
        return result.append('"').toString();
    }
}
