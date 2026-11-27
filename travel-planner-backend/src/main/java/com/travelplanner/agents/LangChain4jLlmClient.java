package com.travelplanner.agents;

import dev.langchain4j.model.chat.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** {@link LlmClient} backed by the LangChain4j chat model; the model is only created on first use. */
@Component
class LangChain4jLlmClient implements LlmClient {

    private final ObjectProvider<ChatModel> chatModel;

    LangChain4jLlmClient(ObjectProvider<ChatModel> chatModel) {
        this.chatModel = chatModel;
    }

    @Override
    public String complete(String prompt) {
        String reply = chatModel.getObject().chat(prompt);
        return reply == null ? "" : reply;
    }
}
