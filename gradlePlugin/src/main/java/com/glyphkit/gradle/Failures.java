package com.glyphkit.gradle;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sorts a failure into a kind. Its message stays here, because it can quote source code. */
final class Failures {
    private static final Pattern TASK = Pattern.compile("task '([^']+)'");

    private Failures() {}

    /** "KIND taskName", where the name has no module in front and may be missing. */
    static String describe(Throwable failure) {
        String task = "";
        StringBuilder text = new StringBuilder();
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 20; depth++, current = current.getCause()) {
            String type = current.getClass().getSimpleName();
            if (type.contains("Cancelled")) return "CANCELLED";
            String message = String.valueOf(current.getMessage());
            text.append(type).append(' ').append(message).append('\n');
            Matcher matcher = TASK.matcher(message);
            if (task.isEmpty() && matcher.find()) task = matcher.group(1).substring(matcher.group(1).lastIndexOf(':') + 1);
        }
        return (kind(task, text.toString()) + " " + task).trim();
    }

    private static String kind(String task, String text) {
        String name = task.toLowerCase();
        if (text.contains("Could not resolve") || text.contains("Could not find ")) return "DEPENDENCY";
        if (text.contains("failing tests") || name.startsWith("test") || name.endsWith("test")) return "TEST";
        if (name.startsWith("compile") || name.startsWith("ksp") || name.startsWith("kapt")) return "COMPILATION";
        if (name.contains("lint") || name.contains("detekt") || name.contains("spotless")) return "LINT";
        if (name.startsWith("install")) return "INSTALL";
        return task.isEmpty() ? "CONFIGURATION" : "OTHER";
    }
}
