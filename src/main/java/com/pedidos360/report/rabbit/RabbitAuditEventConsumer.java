package com.pedidos360.report.rabbit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pedidos360.report.config.RabbitMQConfig;
import com.pedidos360.report.model.AuditEvent;
import com.pedidos360.report.repository.AuditEventRepository;
import com.rabbitmq.client.Channel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

@Component
public class RabbitAuditEventConsumer {

    private static final Logger logger =
            LoggerFactory.getLogger(
                    RabbitAuditEventConsumer.class
            );

    private final AuditEventRepository auditEventRepository;
    private final ObjectMapper objectMapper;

    public RabbitAuditEventConsumer(
            AuditEventRepository auditEventRepository,
            ObjectMapper objectMapper) {

        this.auditEventRepository = auditEventRepository;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = RabbitMQConfig.AUDIT_QUEUE)
    public void consumeOrderEvent(
            Message message,
            Channel channel) throws IOException {

        long deliveryTag =
                message.getMessageProperties().getDeliveryTag();

        String body = new String(
                message.getBody(),
                StandardCharsets.UTF_8
        );

        String eventId;

        try {

            JsonNode json = objectMapper.readTree(body);

            eventId = getText(json, "eventId");

            String orderId = getText(json, "id");

            if (orderId == null) {
                orderId = getText(json, "orderId");
            }

            String status = getText(json, "status");
            String type = getText(json, "type");

            if (type == null && status != null) {
                type = "ORDER_" + status;
            }

            if (eventId == null
                    || orderId == null
                    || type == null) {

                throw new IllegalArgumentException(
                        "Faltan eventId, orderId o tipo de evento"
                );
            }

            if (!auditEventRepository.existsByEventId(eventId)) {

                AuditEvent event = new AuditEvent();

                event.setEventId(eventId);
                event.setOrderId(orderId);
                event.setEventType(type);

                String actor = getText(json, "userId");

                if (actor == null) {
                    actor = getText(json, "customerId");
                }

                if (actor == null) {
                    actor = getText(json, "actor");
                }

                event.setActor(actor);

                event.setDetails(
                        objectMapper.writeValueAsString(json)
                );

                String timestamp = getText(json, "timestamp");

                if (timestamp == null) {
                    timestamp = getText(json, "createdAt");
                }

                if (timestamp == null) {
                    throw new IllegalArgumentException(
                            "El evento no contiene timestamp"
                    );
                }

                event.setTimestamp(
                        LocalDateTime.parse(timestamp)
                );

                auditEventRepository.save(event);

                logger.info(
                        "[RabbitMQ] Evento guardado: {} - {}",
                        eventId,
                        orderId
                );

            } else {

                logger.info(
                        "[RabbitMQ] Evento duplicado omitido: {}",
                        eventId
                );
            }

        } catch (Exception e) {

            logger.error(
                    "[RabbitMQ][NACK] Error procesando evento",
                    e
            );

            channel.basicNack(
                    deliveryTag,
                    false,
                    false
            );

            return;
        }

        channel.basicAck(deliveryTag, false);

        logger.info(
                "[RabbitMQ][ACK] Evento confirmado: {}",
                eventId
        );
    }

    private String getText(JsonNode json, String field) {

        JsonNode node = json.get(field);

        if (node == null || node.isNull()) {
            return null;
        }

        String value = node.asText();

        return value.isBlank() ? null : value;
    }
}