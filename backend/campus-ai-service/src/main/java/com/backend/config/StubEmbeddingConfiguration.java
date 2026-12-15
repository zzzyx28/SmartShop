package com.backend.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile({"stub", "stub-embeddings"})
public class StubEmbeddingConfiguration {

    @Bean
    @Primary
    EmbeddingModel stubEmbeddingModel() {
        return new EmbeddingModel() {
            @Override
            public int dimensions() {
                return 8;
            }

            @Override
            public float[] embed(Document document) {
                return vector(document.getContent());
            }

            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                List<Embedding> results = new ArrayList<>();
                for (int i = 0; i < request.getInstructions().size(); i++) {
                    results.add(new Embedding(vector(request.getInstructions().get(i)), i));
                }
                return new EmbeddingResponse(results);
            }

            private float[] vector(String text) {
                float[] values = new float[dimensions()];
                values[0] = 1;
                for (int i = 0; i < text.length(); i++) {
                    values[Math.floorMod(text.charAt(i), values.length)] += 1;
                }
                return values;
            }
        };
    }
}
