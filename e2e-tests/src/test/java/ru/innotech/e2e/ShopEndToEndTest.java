package ru.innotech.e2e;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;

import ru.innotech.productapi.adapters.controller.dto.request.ProductRequest;
import ru.innotech.productapi.adapters.controller.dto.response.ProductResponse;

/**
 * End-to-end сценарий: клиент -> gateway-api (маршрут /product/**, StripPrefix, CircuitBreaker)
 * -> product-api -> PostgreSQL; внешний сервис скидок заглушается WireMock.
 * Оба сервиса стартуют как отдельные процессы из собранных bootJar-ов на случайных портах.
 */
class ShopEndToEndTest {

    private static final String GATEWAY_PRODUCTS_PATH = "/product/api/v1/products";
    private static final Duration STARTUP_TIMEOUT = Duration.ofMinutes(3);

    private static PostgreSQLContainer<?> postgres;
    private static WireMockServer discountWireMock;
    private static Process productApiProcess;
    private static Process gatewayProcess;
    private static RestClient gatewayClient;

    @BeforeAll
    static void startStack() throws IOException, InterruptedException {
        postgres = new PostgreSQLContainer<>("postgres:12.3")
                .withReuse(true)
                .withUsername("sa")
                .withPassword("sa")
                .withDatabaseName("product");
        postgres.start();

        discountWireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        discountWireMock.start();

        int productApiPort = TestSocketUtils.findAvailableTcpPort();
        productApiProcess = startService(
                Path.of(System.getProperty("e2e.product.jar")),
                Path.of("build", "e2e-logs", "product-api.log"),
                "--server.port=" + productApiPort,
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--spring.jpa.hibernate.ddl-auto=update",
                "--eureka.client.enabled=false",
                "--spring.cloud.config.enabled=false",
                "--spring.config.import=optional:configserver:",
                "--resilience4j.ratelimiter.instances.getProductLimiter.limit-for-period=1000",
                "--spring.cloud.openfeign.client.config.discout-api.url=http://localhost:" + discountWireMock.port());
        waitUntilHealthy(productApiProcess, Path.of("build", "e2e-logs", "product-api.log"), productApiPort);

        int gatewayPort = TestSocketUtils.findAvailableTcpPort();
        gatewayProcess = startService(
                Path.of(System.getProperty("e2e.gateway.jar")),
                Path.of("build", "e2e-logs", "gateway-api.log"),
                "--server.port=" + gatewayPort,
                "--eureka.client.enabled=false",
                "--spring.cloud.service-registry.auto-registration.enabled=false",
                "--spring.cloud.config.enabled=false",
                "--spring.config.import=optional:configserver:",
                "--spring.cloud.gateway.server.webflux.routes[0].id=product-api",
                "--spring.cloud.gateway.server.webflux.routes[0].uri=http://localhost:" + productApiPort,
                "--spring.cloud.gateway.server.webflux.routes[0].predicates[0]=Path=/product/**",
                "--spring.cloud.gateway.server.webflux.routes[0].filters[0]=StripPrefix=1",
                "--spring.cloud.gateway.server.webflux.routes[0].filters[1]=CircuitBreaker=productApiCircuitBreaker",
                "--spring.cloud.gateway.server.webflux.routes[0].metadata.response-timeout=3000",
                "--spring.cloud.gateway.server.webflux.routes[0].metadata.connect-timeout=200");
        waitUntilHealthy(gatewayProcess, Path.of("build", "e2e-logs", "gateway-api.log"), gatewayPort);

        gatewayClient =
                RestClient.builder().baseUrl("http://localhost:" + gatewayPort).build();

        Runtime.getRuntime().addShutdownHook(new Thread(ShopEndToEndTest::stopProcesses));
    }

    @AfterAll
    static void stopStack() {
        stopProcesses();
        if (discountWireMock != null) {
            discountWireMock.stop();
        }
        if (postgres != null) {
            postgres.stop();
        }
    }

    private static Process startService(Path jar, Path logFile, String... args)
            throws IOException, InterruptedException {
        Files.createDirectories(logFile.getParent());
        List<String> command = new ArrayList<>();
        command.add(ProcessHandle.current().info().command().orElse("java"));
        command.add("-jar");
        command.add(jar.toAbsolutePath().toString());
        command.addAll(Arrays.asList(args));
        ProcessBuilder processBuilder =
                new ProcessBuilder(command).redirectOutput(logFile.toFile()).redirectErrorStream(true);
        return processBuilder.start();
    }

    private static void waitUntilHealthy(Process process, Path logFile, int port) throws InterruptedException {
        Instant deadline = Instant.now().plus(STARTUP_TIMEOUT);
        while (Instant.now().isBefore(deadline)) {
            if (!process.isAlive()) {
                throw new IllegalStateException(
                        "Service process died during startup, log tail:%n%s".formatted(readLogTail(logFile)));
            }
            if (isHealthy(port)) {
                return;
            }
            Thread.sleep(500);
        }
        throw new IllegalStateException(
                "Service did not become healthy in %s, log tail:%n%s".formatted(STARTUP_TIMEOUT, readLogTail(logFile)));
    }

    private static boolean isHealthy(int port) {
        try {
            ResponseEntity<String> response = RestClient.create()
                    .get()
                    .uri("http://localhost:" + port + "/actuator/health")
                    .retrieve()
                    .toEntity(String.class);
            return response.getStatusCode() == HttpStatus.OK && response.getBody() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String readLogTail(Path logFile) {
        try {
            List<String> lines = Files.readAllLines(logFile);
            return String.join("\n", lines.subList(Math.max(0, lines.size() - 60), lines.size()));
        } catch (IOException e) {
            return "<log file is not readable: " + e.getMessage() + ">";
        }
    }

    private static void stopProcesses() {
        if (gatewayProcess != null) {
            gatewayProcess.destroy();
        }
        if (productApiProcess != null) {
            productApiProcess.destroy();
        }
    }

    @Test
    void whenProductLifecycleThroughGatewayThenSuccess() {
        ProductRequest created =
                new ProductRequest("e2e-product", "created by e2e test", new BigDecimal("199.99"), "RUB");

        ResponseEntity<Void> createResponse = gatewayClient
                .post()
                .uri(GATEWAY_PRODUCTS_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(created)
                .retrieve()
                .toBodilessEntity();
        assertThat(createResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ProductResponse[] products =
                gatewayClient.get().uri(GATEWAY_PRODUCTS_PATH).retrieve().body(ProductResponse[].class);
        assertThat(products).isNotNull();
        ProductResponse createdProduct = Arrays.stream(products)
                .filter(product -> created.name().equals(product.name()))
                .findFirst()
                .orElseThrow();
        Long id = createdProduct.id();

        ResponseEntity<ProductResponse> fetched = gatewayClient
                .get()
                .uri(GATEWAY_PRODUCTS_PATH + "/{id}", id)
                .retrieve()
                .toEntity(ProductResponse.class);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody()).isNotNull();
        assertThat(fetched.getBody().name()).isEqualTo(created.name());
        assertThat(fetched.getBody().description()).isEqualTo(created.description());
        assertThat(fetched.getBody().price()).isEqualByComparingTo(created.price());
        assertThat(fetched.getBody().currency()).isEqualTo(created.currency());

        ProductRequest renamed =
                new ProductRequest("e2e-product-renamed", "updated by e2e test", new BigDecimal("249.99"), "USD");
        ResponseEntity<ProductResponse> updated = gatewayClient
                .put()
                .uri(GATEWAY_PRODUCTS_PATH + "/{id}", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body(renamed)
                .retrieve()
                .toEntity(ProductResponse.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody()).isNotNull();
        assertThat(updated.getBody().name()).isEqualTo(renamed.name());
        assertThat(updated.getBody().price()).isEqualByComparingTo(renamed.price());

        discountWireMock.stubFor(get(urlPathEqualTo("/api/v1/discounts"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("[{\"productId\":" + id + ",\"discount\":0.15}]")));

        ResponseEntity<Void> discountsUpdated =
                gatewayClient.patch().uri(GATEWAY_PRODUCTS_PATH).retrieve().toBodilessEntity();
        assertThat(discountsUpdated.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<ProductResponse> discounted = gatewayClient
                .get()
                .uri(GATEWAY_PRODUCTS_PATH + "/{id}", id)
                .retrieve()
                .toEntity(ProductResponse.class);
        assertThat(discounted.getBody()).isNotNull();
        assertThat(discounted.getBody().discount()).isEqualByComparingTo(new BigDecimal("0.15"));
        assertThat(discounted.getBody().price()).isEqualByComparingTo(renamed.price());

        ResponseEntity<Void> deleted = gatewayClient
                .delete()
                .uri(GATEWAY_PRODUCTS_PATH + "/{id}", id)
                .retrieve()
                .toBodilessEntity();
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThatThrownBy(() -> gatewayClient
                        .get()
                        .uri(GATEWAY_PRODUCTS_PATH + "/{id}", id)
                        .retrieve()
                        .toEntity(ProductResponse.class))
                .isInstanceOf(HttpClientErrorException.NotFound.class);

        ProductResponse[] remaining =
                gatewayClient.get().uri(GATEWAY_PRODUCTS_PATH).retrieve().body(ProductResponse[].class);
        assertThat(remaining).isNotNull();
        assertThat(Arrays.stream(remaining).noneMatch(product -> renamed.name().equals(product.name())))
                .isTrue();
    }
}
