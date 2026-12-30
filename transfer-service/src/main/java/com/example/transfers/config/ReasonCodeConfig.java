package com.example.transfers.config;

import com.example.transfers.models.reasoncode.ReasonCodeCatalog;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

/** Reads the lists once, at the start. They come with the code, so they cannot change while it runs. */
@Configuration
class ReasonCodeConfig {

    @Bean
    ReasonCodeCatalog reasonCodes() throws IOException {
        return new ReasonCodeCatalog(read("rejection-reasons"), read("return-reasons"));
    }

    private static Map<String, String> read(String list) throws IOException {
        Properties codes = new Properties();
        ClassPathResource resource = new ClassPathResource("iso20022/" + list + ".properties");
        try (Reader file = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
            codes.load(file);
        }
        return codes.stringPropertyNames().stream().collect(Collectors.toMap(code -> code, codes::getProperty));
    }
}
