package np.com.manjultamrakar.glyphkit.gradle;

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

public abstract class GlyphKitPlugin implements Plugin<Settings> {
    static volatile long configuringSince;

    @Inject protected abstract FlowScope getFlowScope();
    @Inject protected abstract FlowProviders getFlowProviders();
    @Inject protected abstract BuildEventsListenerRegistry getEvents();
    @Inject protected abstract ObjectFactory getObjects();

    @Override
    public void apply(Settings settings) {
        Gradle gradle = settings.getGradle();
        if (gradle.getParent() != null || Boolean.getBoolean("idea.sync.active")) return;
        configuringSince = System.currentTimeMillis();
        boolean studio = settings.getStartParameter().getProjectProperties().containsKey("android.injected.invoked.from.ide");
        Provider<BuildReporter> reporter = gradle.getSharedServices().registerIfAbsent("glyphkit", BuildReporter.class, spec -> {
            spec.getParameters().getRoot().set(settings.getRootDir().getPath());
            spec.getParameters().getStartedBy().set(studio ? "android-studio" : "terminal");
        });
        MapProperty<String, String> results = getObjects().mapProperty(String.class, String.class);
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
