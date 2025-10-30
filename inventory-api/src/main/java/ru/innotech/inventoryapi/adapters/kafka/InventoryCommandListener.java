package ru.innotech.inventoryapi.adapters.kafka;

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
import ru.innotech.inventoryapi.adapters.repository.ReservationRepository;
import ru.innotech.inventoryapi.core.model.Reservation;
import ru.innotech.inventoryapi.core.model.ReservationStatus;
import ru.innotech.inventoryapi.core.model.shared.MessageEnvelope;
import ru.innotech.inventoryapi.core.model.shared.StockReservationCanceledEventPayload;
import ru.innotech.inventoryapi.core.model.shared.StockReservedEventPayload;

import java.time.Instant;
import java.util.UUID;

import static ru.innotech.inventoryapi.core.model.ReservationStatus.CANCELED;
import static ru.innotech.inventoryapi.core.model.ReservationStatus.RESERVED;

@Slf4j
@Component
@RequiredArgsConstructor
public class InventoryCommandListener {

    private final ReservationRepository reservationRepository;
    private final ObjectMapper mapper;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Value("${topics.inventory.replies}")
    private String inventoryReplies;

    @Transactional
    @KafkaListener(topics = "${topics.inventory.commands}")
    public void onCommands(String raw) throws JsonProcessingException {
        JsonNode node = mapper.readTree(raw);
        String type = node.get("type").asText();
        String orderId = node.get("payload").get("orderId").asText();

        switch (type) {
            case "ReserveStockCommand" -> reserveStock(orderId);
            case "CancelReserveCommand" -> cancelReservation(orderId);
        }
    }

    private void cancelReservation(String orderId) throws JsonProcessingException {
        updateReservation(orderId, RESERVED);
        sendResponse(orderId,  "StockReservedEvent", new StockReservedEventPayload(orderId));
    }

    private void reserveStock(String orderId) throws JsonProcessingException {
        updateReservation(orderId, CANCELED);
        sendResponse(orderId,  "StockReservationCanceledEvent",
                new StockReservationCanceledEventPayload(orderId));
    }

    private void updateReservation(String orderId, ReservationStatus reservationStatus) {
        Reservation r = reservationRepository.findByOrderId(orderId).orElseGet( () ->
                Reservation.builder()
                        .orderId(orderId)
                        .build()
        );
        r.setStatus(RESERVED);
        reservationRepository.save(r);
    }

    private <T> void sendResponse(String orderId, String type, T payload) throws JsonProcessingException {
        MessageEnvelope<T> evt = MessageEnvelope.<T>builder()
                .messageId(UUID.randomUUID().toString())
                .orderId(orderId)
                .type(type)
                .timestamp(Instant.now())
                .payload(payload)
                .build();

        var data = mapper.writeValueAsString(evt);
        kafkaTemplate.send(inventoryReplies, orderId, data);
        log.info("Message {} was sent", data);

    }

}
