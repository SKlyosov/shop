# Test templates (extracted from `product-api`)

These are the exact idioms used by the reference tests. Copy them; do not invent
alternative styles (AssertJ, `@WebMvcTest`, `@DataJpaTest`, `TestRestTemplate`).

## Unit test — `core/service/ProductServiceTest` pattern

```java
package ru.innotech.productapi.core.service;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import ru.innotech.productapi.ProductTestUtil;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {
    @Mock
    private ProductRepository productRepository;

    // ... one @Mock per constructor dependency

    @InjectMocks
    private ProductService productService;

    @Test
    void whenGetProductByIdThenSuccess() {
        Mockito.when(productRepository.findById(1L))
                .thenReturn(Optional.of(ProductTestUtil.product1Mock()));
        ProductResponse actual = productService.getProduct(1L);
        Assertions.assertEquals(ProductTestUtil.product1ResponseMock(null), actual);
    }

    @Test
    void whenGetProductByIdThenEntityNotFound() {
        Mockito.when(productRepository.findById(1L)).thenReturn(Optional.empty());
        Assertions.assertThrows(NotFoundException.class, () -> productService.getProduct(1L));
    }
}
```

Rules: one `whenXThenY` test per behavior branch (success + each error path);
verify side effects with `Mockito.verify(..., Mockito.times(n))`.

## Integration test — `adapters/controller/ProductControllerTest` pattern

```java
package ru.innotech.productapi.adapters.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

class ProductControllerTest extends AbstractIntegrationTest {

    @Test
    void whenGetProductByIdThenSuccess() throws Exception {
        Product product = ProductTestUtil.product1Mock();
        productRepository.save(product); // seed via the repository, then hit HTTP

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/products/{id}", product.getId())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpectAll(
                        MockMvcResultMatchers.status().isOk(),
                        MockMvcResultMatchers.jsonPath("$.name").value("Product1"));
    }

    @Test
    void whenCreateProductThenSuccess() throws Exception {
        ProductRequest request = ProductTestUtil.productCreateRequest();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(MockMvcResultMatchers.status().isCreated());

        // assert the real effect, not only the status
        Assertions.assertEquals(1, productRepository.findAll().size());
    }
}
```

`AbstractIntegrationTest` already provides `mockMvc`, the repositories,
`objectMapper`, the PostgreSQL container, the WireMock server, and a
`deleteAll()` before every test — extend it, never duplicate it.

## WireMock stub for the discount API

```java
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;

WireMock.stubFor(WireMock.get(WireMock.urlPathEqualTo("/api/v1/discounts"))
        .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        [{ "productId": %d, "discount": 0.15 }]
                        """
                        .formatted(product.getId()))));
```

Static JSON fixtures for stubs can also live in
`src/test/resources/__files/` with mappings in `src/test/resources/mappings/`.

## Fixtures — `ProductTestUtil` pattern

```java
package ru.innotech.productapi; // test root package of the module

import lombok.experimental.UtilityClass;

@UtilityClass
public class ProductTestUtil {
    public static Product product1Mock() {
        return Product.builder()
                .name("Product1")
                .description("Description of product1")
                .price(BigDecimal.valueOf(100))
                .currency("RUB")
                .discount(BigDecimal.ZERO)
                .status(ProductStatus.ACTIVE)
                .build();
    }

    public static ProductResponse product1ResponseMock(Long id) {
        return new ProductResponse(
                id, "Product1", "Description of product1", BigDecimal.valueOf(100), "RUB", BigDecimal.ZERO);
    }
}
```

Add one factory per entity/DTO variant you need; reuse them across unit and
integration tests so both assert against the same data.
