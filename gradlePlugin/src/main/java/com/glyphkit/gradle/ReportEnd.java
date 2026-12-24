package com.glyphkit.gradle;

import org.gradle.api.flow.FlowAction;
import org.gradle.api.flow.FlowParameters;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.services.ServiceReference;
import org.gradle.api.tasks.Input;

/** Runs when the build is over, however it ended. */
public abstract class ReportEnd implements FlowAction<ReportEnd.Parameters> {
    public interface Parameters extends FlowParameters {
        @ServiceReference("glyphkit") Property<BuildReporter> getReporter();
        /** Test task to the folder with its results. */
        @Input MapProperty<String, String> getTestResults();
        @Input Property<String> getFailure();
    }

    @Override
    public void execute(Parameters parameters) {
        parameters.getReporter().get().end(parameters.getFailure().get(), parameters.getTestResults().get());
    }
}
