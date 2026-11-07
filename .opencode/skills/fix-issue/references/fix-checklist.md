# Bugfix checklist & code idioms (from `product-api`)

## Checklist

1. [ ] Issue mapped to a runnable module (`config-server`, `eureka-server`,
       `gateway-api`, `product-api`); skeletons untouched.
2. [ ] Failing regression test written and confirmed red for the reported reason.
3. [ ] Root cause identified in `core/service` (or the failing adapter).
4. [ ] Fix follows the project idiom (constructor injection, MDC logging,
       error metrics, `core/exception` + `CustomExceptionHandler`).
5. [ ] Regression test green; full module suite green.
6. [ ] `spotlessApply` → `spotlessCheck` → `checkstyleMain`/`checkstyleTest` clean.
7. [ ] Module still builds (`bootJar`).
8. [ ] Commit `fix: ...` on a `feature/<short-name>` branch off `main`.

## Error path idiom — every service method (`ProductService`)

```java
@Transactional
public void deleteProduct(Long id) {
    try (var op = MDC.putCloseable("op", "deleteProduct");
            var idc = MDC.putCloseable("productId", String.valueOf(id))) {

        log.info("Delete product: start");
        productRepository.deleteById(id);
        log.info("Delete product: done");
    } catch (Exception e) {
        metricsService.incrementErrorCounter("deleteProduct");
        log.error("Delete product: failed - {}", e.getMessage());
        throw e; // never swallow
    }
}
```

## "Not found" idiom — throw domain exception, map in the advice

```java
Product product = productRepository.findById(id).orElseThrow(() -> {
    log.warn("Get product: product not found");
    return new NotFoundException("Product with id %s is not found".formatted(id));
});
```

```java
@ExceptionHandler(NotFoundException.class)
public final ResponseEntity<ExceptionResponse> handleException(NotFoundException exception, WebRequest webRequest) {
    ExceptionResponse exceptionResponse = new ExceptionResponse(
            exception.getMessage(), LocalDateTime.now(), webRequest.getDescription(false));
    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(exceptionResponse);
}
```

A new error kind = new top-level exception in `core/exception` + a handler
method here. Do not encode error semantics into `IllegalArgument`/optional
wrappers.

## Resilience4j fallback idiom (`getProductFallback`)

```java
@RateLimiter(name = "getProductLimiter", fallbackMethod = "getProductFallback")
public ProductResponse getProduct(Long id) { ... }

private ProductResponse getProductFallback(Long id, RuntimeException ex) {
    log.error(ex.getMessage(), ex);
    if (ex instanceof RequestNotPermitted) {
        throw new TooManyRequestsException();
    }
    throw ex;
}
```

The fallback signature is (original args + the exception), package-private,
same class. Changing the guarded method's signature must update the fallback.

## Debugging hooks in this repo

- Log correlation: MDC keys `op`, `productId`, `batchSize` → Fluent Bit →
  Kibana (`/actuator/prometheus` feeds Grafana; error counters are
  `MetricsService.incrementErrorCounter(op)`).
- Traces: OTel Collector → Jaeger (see docker-compose).
- External dependency failure: the discount call is Feign
  (`adapters/discount/DiscountClient`, `@FeignClient(name = "discout-api")`).
  Reproduce with WireMock stubs in tests — see the `write-test` skill,
  `references/examples.md`.
