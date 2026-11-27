package com.travelplanner.config;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.time.Duration;

/**
 * OpenAI-compatible chat model (Ollama, Groq, OpenAI), configured by the same variables as
 * {@code app/core/llm.py}. It is lazy: with {@code USE_LLM=false} nothing is created.
 */
@Configuration(proxyBeanMethods = false)
public class LlmConfig {

    @Bean
    @Lazy
    public ChatModel chatModel(AppProperties props, ObjectProvider<ChatModelListener> listeners) {
        return OpenAiChatModel.builder()
                .baseUrl(props.openaiApiBase())
                .apiKey(props.openaiApiKey())
                .modelName(props.modelName())
                .temperature(props.llmTemperature())
                .timeout(Duration.ofSeconds(props.agentTimeout()))
                .maxRetries(2)
                .listeners(listeners.orderedStream().toList())
                .build();
    }
}
