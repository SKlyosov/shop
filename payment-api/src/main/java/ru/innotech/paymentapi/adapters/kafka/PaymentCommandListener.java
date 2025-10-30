package ru.innotech.paymentapi.adapters.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.innotech.paymentapi.adapters.repository.PaymentRepository;
import ru.innotech.paymentapi.core.model.Payment;
import ru.innotech.paymentapi.core.model.PaymentStatus;
import ru.innotech.paymentapi.core.model.shared.MessageEnvelope;
import ru.innotech.paymentapi.core.model.shared.PaymentCancelledEventPayload;
import ru.innotech.paymentapi.core.model.shared.ReserveStockCommandPayload;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;

import static ru.innotech.paymentapi.core.model.PaymentStatus.AUTHORIZED;
import static ru.innotech.paymentapi.core.model.PaymentStatus.CANCELLED;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentCommandListener {

    private final PaymentRepository paymentRepository;
    private final ObjectMapper mapper;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Value("${topics.orders.input}")
    private String ordersInput;

    @Value("${topics.inventory.commands}")
    private String inventoryCommands;

    @KafkaListener(topics = "${topics.orders.events}")
    @Transactional
    public void onCommands(String raw) throws JsonProcessingException {
        log.info("Message {} was received", raw);
        JsonNode node = mapper.readTree(raw);
        String type = node.get("type").asText();
        JsonNode payload = node.get("payload");
        String orderId = payload.get("orderId").asText();
        BigDecimal amount = payload.get("amount").decimalValue();

        switch (type) {
            case "PaymentAuthorizedEventPayload" -> authorizePayment(orderId, amount);
            case "PaymentCancelEventPayload" -> cancelPayment(orderId, amount);
        }

    }

    @KafkaListener(topics = "${topics.inventory.replies}")
    @Transactional
    public void onInventoryReplies(String raw) throws JsonProcessingException {
        log.info("Message {} was received", raw);
        JsonNode node = mapper.readTree(raw);
        String type = node.get("type").asText();
        JsonNode payload = node.get("payload");
        String orderId = payload.get("orderId").asText();


        switch (type) {
            case "StockReservedEvent" -> stockReserved(orderId);
            case "StockReservationCanceledEvent" -> cancelPayment(orderId);
        }

    }

    private void stockReserved(String orderId) throws JsonProcessingException {
        sendMessage(inventoryCommands, orderId, "PaymentAuthorizedEvent",  new ReserveStockCommandPayload(orderId, Collections.emptyList()));
    }

    private void cancelPayment(String orderId, BigDecimal ... amount) throws JsonProcessingException {
        updatePayment(orderId, CANCELLED, amount);
        sendMessage(ordersInput, orderId, "PaymentCancelledEvent",  new PaymentCancelledEventPayload(orderId));
    }

    private void authorizePayment(String orderId, BigDecimal amount) throws JsonProcessingException {
        updatePayment(orderId, AUTHORIZED, amount);
        sendMessage(inventoryCommands, orderId, "ReserveStockCommand",  new ReserveStockCommandPayload(orderId, Collections.emptyList()));
    }

    private void updatePayment(String orderId, PaymentStatus paymentStatus, BigDecimal ... amount) {
        Payment p = paymentRepository.findByOrderId(orderId).orElseGet( () ->
                Payment.builder()
                        .orderId(orderId)
                        .build()
        );
        if (amount.length > 0)
            p.setAmount(amount[0]);
        p.setStatus(paymentStatus);
        paymentRepository.save(p);
    }

    private <T> void sendMessage(String topic, String orderId, String type, T payload) throws JsonProcessingException {
        MessageEnvelope<T> evt = MessageEnvelope.<T>builder()
                .messageId(UUID.randomUUID().toString())
                .orderId(orderId)
                .type(type)
                .timestamp(Instant.now())
                .payload(payload)
                .build();

        var data = mapper.writeValueAsString(evt);
        kafkaTemplate.send(topic, orderId, data);
        log.info("Message {} was sent", data);

    }

}
