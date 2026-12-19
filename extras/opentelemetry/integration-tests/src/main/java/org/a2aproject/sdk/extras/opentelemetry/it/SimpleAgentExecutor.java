package org.a2aproject.sdk.extras.opentelemetry.it;

import io.opentelemetry.api.trace.Span;
import org.a2aproject.sdk.A2A;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.A2AError;
import org.a2aproject.sdk.spec.TextPart;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Simple AgentExecutor for integration testing.
 * Echoes back the user's message and completes the task immediately.
 */
@ApplicationScoped
public class SimpleAgentExecutor implements AgentExecutor {

    @Override
    public void execute(RequestContext context, AgentEmitter emitter) throws A2AError {
        Span.current().setAttribute("app.task.type", "echo");
        // If task doesn't exist, create it
        if (context.getTask() == null) {
            emitter.submit();
        }

        // Get the user's message
        String userText = context.getMessage().parts().stream()
                .filter(part -> part instanceof TextPart)
                .map(part -> ((TextPart) part).text())
                .findFirst()
                .orElse("");

        // Echo it back
        String response = "Echo: " + userText;
        emitter.complete(A2A.toAgentMessage(response));
    }

    @Override
    public void cancel(RequestContext context, AgentEmitter emitter) throws A2AError {
        emitter.cancel();
    }
}
