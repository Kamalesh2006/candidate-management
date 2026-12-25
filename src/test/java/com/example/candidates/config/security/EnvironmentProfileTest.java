package com.example.candidates.config.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnvironmentProfileTest {

    @Test
    void devTestAndProdProfilesConfigureDistinctSecurityAndRuntimeDefaults() {
        Properties base = loadYaml("application.yml");
        Properties dev = loadYaml("application-dev.yml");
        Properties test = loadYaml("application-test.yml");
        Properties prod = loadYaml("application-prod.yml");

        // Case-insensitive APP_ENV profile groups
        assertThat(base.getProperty("spring.profiles.group.DEV")).isEqualTo("dev");
        assertThat(base.getProperty("spring.profiles.group.TEST")).isEqualTo("test");
        assertThat(base.getProperty("spring.profiles.group.Production")).isEqualTo("prod");
        assertThat(base.getProperty("spring.profiles.group.PRODUCTION")).isEqualTo("prod");

        // Swagger UI enabled in DEV/TEST, disabled in PROD
        assertThat(dev.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("true");
        assertThat(test.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("true");
        assertThat(prod.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
        assertThat(prod.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");

        // Logging verbosity
        assertThat(dev.getProperty("logging.level.com.example.candidates")).contains("DEBUG");
        assertThat(prod.getProperty("logging.level.com.example.candidates")).contains("INFO");

        // Prod enforces SSL and larger connection pool
        assertThat(prod.getProperty("spring.datasource.url")).contains("requireSSL=${DB_REQUIRE_SSL:true}");
        assertThat(prod.getProperty("spring.datasource.hikari.maximum-pool-size")).contains("20");
    }

    @Test
    void productionValidatorRejectsMissingWeakAndDemoPasswords() {
        ProductionSecurityValidator missingDb = new ProductionSecurityValidator(
                "candidate_app", "",
                "StrongAdmin!234", "StrongHr!23456", "StrongRecruit!23", "StrongInterv!234"
        );
        assertThatThrownBy(missingDb::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB_PASSWORD");

        ProductionSecurityValidator demoRole = new ProductionSecurityValidator(
                "candidate_app", "StrongDbPass!987",
                "admin123", "StrongHr!23456", "StrongRecruit!23", "StrongInterv!234"
        );
        assertThatThrownBy(demoRole::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_ADMIN_PASSWORD")
                .hasMessageContaining("demo");

        ProductionSecurityValidator tooShort = new ProductionSecurityValidator(
                "candidate_app", "StrongDbPass!987",
                "StrongAdmin!234", "short", "StrongRecruit!23", "StrongInterv!234"
        );
        assertThatThrownBy(tooShort::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 12");

        ProductionSecurityValidator valid = new ProductionSecurityValidator(
                "candidate_app", "StrongDbPass!987",
                "StrongAdmin!234", "StrongHr!23456", "StrongRecruit!23", "StrongInterv!234"
        );
        assertThatCode(valid::afterPropertiesSet).doesNotThrowAnyException();
    }

    private Properties loadYaml(String resourceName) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource(resourceName));
        Properties props = factory.getObject();
        assertThat(props).isNotNull();
        return props;
    }
}
