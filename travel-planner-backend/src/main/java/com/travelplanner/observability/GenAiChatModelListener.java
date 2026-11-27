package com.travelplanner.observability;

import com.travelplanner.config.AppProperties;
import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;

/**
 * Turns every LangChain4j chat request into a {@code <provider>.chat} span and records the GenAI metrics.
 * {@code LlmConfig} registers all
 * {@link ChatModelListener} beans on the model, so this one is picked up automatically.
 *
 * <p>LangChain4j calls the listener on the thread that calls the model, so the new span is a child of the
 * agent span that is current there. The span travels from {@code onRequest} to {@code onResponse} /
 * {@code onError} in the shared {@code attributes()} map of the contexts, as a {@code ChatCall}.
 */
@Component
public class GenAiChatModelListener implements ChatModelListener {

    private static final String SPAN = GenAiChatModelListener.class.getName() + ".span";

    private final GenAiTelemetry telemetry;
    private final String provider;
    private final String serverAddress;
    private final int serverPort;

    public GenAiChatModelListener(GenAiTelemetry telemetry, AppProperties properties) {
        this.telemetry = telemetry;
        String baseUrl = properties.openaiApiBase();
        this.provider = providerName(baseUrl);
        URI uri = parse(baseUrl);
        this.serverAddress = uri != null ? uri.getHost() : null;
        this.serverPort = uri != null ? port(uri) : 0;
    }

    @Override
    public void onRequest(ChatModelRequestContext context) {
        context.attributes().put(SPAN,
                telemetry.startChat(provider, serverAddress, serverPort, context.chatRequest()));
    }

    @Override
    public void onResponse(ChatModelResponseContext context) {
        if (context.attributes().remove(SPAN) instanceof GenAiTelemetry.ChatCall call) {
            telemetry.chatFinished(call, context.chatResponse());
        }
    }

    @Override
    public void onError(ChatModelErrorContext context) {
        if (context.attributes().remove(SPAN) instanceof GenAiTelemetry.ChatCall call) {
            telemetry.chatFailed(call, context.error());
        }
    }

    /**
     * The {@code gen_ai.provider.name} for an OpenAI-compatible endpoint: {@code ollama} for the Ollama port
     * or host, {@code groq} for Groq, otherwise {@code openai}.
     */
    static String providerName(String baseUrl) {
        URI uri = parse(baseUrl);
        String host = uri != null && uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        if (host.contains("groq")) {
            return "groq";
        }
        if (host.contains("ollama") || (uri != null && uri.getPort() == 11434)) {
            return "ollama";
        }
        return "openai";
    }

    private static URI parse(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        try {
            return URI.create(baseUrl.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static int port(URI uri) {
        if (uri.getPort() > 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : "http".equalsIgnoreCase(uri.getScheme()) ? 80 : 0;
    }
}
