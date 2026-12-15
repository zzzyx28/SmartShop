package com.backend.config;
import org.springframework.context.annotation.*;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.*;
import java.util.*;
@Configuration @Profile("stub")
public class StubModelConfiguration {
 @Bean @Primary ChatModel stubChatModel(){return new ChatModel(){
  public ChatOptions getDefaultOptions(){return ChatOptionsBuilder.builder().build();}
  public ChatResponse call(Prompt prompt){return new ChatResponse(List.of(new Generation("[本地模型替身] 此回答仅用于验证接口、SSE 与服务调用。")));}
  public reactor.core.publisher.Flux<ChatResponse> stream(Prompt prompt){return reactor.core.publisher.Flux.just(call(prompt));}
 };}
}
