package com.glyphkit.gradle;

import javax.inject.Inject;
import org.gradle.api.Plugin;
import org.gradle.api.Task;
import org.gradle.api.flow.FlowProviders;
import org.gradle.api.flow.FlowScope;
import org.gradle.api.initialization.Settings;
import org.gradle.api.invocation.Gradle;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.testing.AbstractTestTask;
import org.gradle.build.event.BuildEventsListenerRegistry;

/** Reports each build to GlyphKit's desktop agent on this computer: that it began, how long it took and how it ended. */
public abstract class GlyphKitPlugin implements Plugin<Settings> {
    /** Set while a build is configured. A build from the configuration cache skips that, and then counts from its first task. */
    static volatile long configuringSince;

    @Inject protected abstract FlowScope getFlowScope();
    @Inject protected abstract FlowProviders getFlowProviders();
    @Inject protected abstract BuildEventsListenerRegistry getEvents();
    @Inject protected abstract ObjectFactory getObjects();

    @Override
    public void apply(Settings settings) {
        Gradle gradle = settings.getGradle();
        // Builds inside this one, and Android Studio reading the project, aren't what a person started.
        if (gradle.getParent() != null || Boolean.getBoolean("idea.sync.active")) return;
        configuringSince = System.currentTimeMillis();
        boolean studio = settings.getStartParameter().getProjectProperties().containsKey("android.injected.invoked.from.ide");
        Provider<BuildReporter> reporter = gradle.getSharedServices().registerIfAbsent("glyphkit", BuildReporter.class, spec -> {
            spec.getParameters().getRoot().set(settings.getRootDir().getPath());
            spec.getParameters().getStartedBy().set(studio ? "android-studio" : "terminal");
        });
        MapProperty<String, String> results = getObjects().mapProperty(String.class, String.class);
        // As plain text, because the location itself can't be asked for before its task has run.
        gradle.getTaskGraph().whenReady(graph -> {
            for (Task task : graph.getAllTasks()) {
                if (task instanceof AbstractTestTask) results.put(task.getPath(), ((AbstractTestTask) task).getReports().getJunitXml().getOutputLocation().get().getAsFile().getPath());
            }
        });
        getEvents().onTaskCompletion(reporter);
        getFlowScope().always(ReportEnd.class, spec -> {
            spec.getParameters().getReporter().set(reporter);
            spec.getParameters().getTestResults().set(results);
            spec.getParameters().getFailure().set(getFlowProviders().getBuildWorkResult().map(result -> result.getFailure().map(Failures::describe).orElse("")));
        });
    }
}
