package com.bprr.ecm.events;

import com.bprr.ecm.common.config.EcmProperties;
import com.bprr.ecm.common.util.Json;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Kafka transport ({@code ecm.events.publisher=kafka}). Each {@link EventHandler}
 * gets its own consumer group; failures are retried with exponential backoff and
 * then routed to {@code <topic>.DLT} dead-letter topics.
 */
@Configuration
@ConditionalOnProperty(prefix = "ecm.events", name = "publisher", havingValue = "kafka")
public class KafkaEventBusConfig {
  private static final Logger log = LoggerFactory.getLogger(KafkaEventBusConfig.class);

  @Bean
  EventPublisher kafkaEventPublisher(KafkaTemplate<String, String> template, EcmProperties props) {
    String prefix = props.getEvents().getTopicPrefix();
    return event -> template.send(prefix + event.type(),
            event.documentId() == null ? event.eventId().toString() : event.documentId().toString(),
            Json.write(event))
        .get(10, TimeUnit.SECONDS);
  }

  @Bean
  SmartLifecycle kafkaHandlerContainers(EventDispatcher dispatcher, ConsumerFactory<String, String> consumerFactory,
                                        KafkaTemplate<String, String> template, EcmProperties props) {
    String prefix = props.getEvents().getTopicPrefix();
    List<ConcurrentMessageListenerContainer<String, String>> containers = new ArrayList<>();
    EcmProperties.Events cfg = props.getEvents();
    for (EventHandler handler : dispatcher.handlers()) {
      if (!cfg.isConsume() || (!cfg.getConsumers().isEmpty() && !cfg.getConsumers().contains(handler.consumerName()))) {
        continue;
      }
      String[] topics = handler.topics().stream().map(t -> prefix + t).toArray(String[]::new);
      ContainerProperties cp = new ContainerProperties(topics);
      cp.setGroupId("ecm-" + handler.consumerName());
      cp.setAckMode(ContainerProperties.AckMode.RECORD);
      cp.getKafkaConsumerProperties().setProperty(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
      cp.setMessageListener((MessageListener<String, String>) record ->
          dispatcher.invoke(handler, Json.read(record.value(), DomainEvent.class)));
      ConcurrentMessageListenerContainer<String, String> c = new ConcurrentMessageListenerContainer<>(consumerFactory, cp);
      c.setConcurrency(Math.max(1, props.getEvents().getConsumerThreads()));
      ExponentialBackOff backOff = new ExponentialBackOff(1000L, 2.0);
      backOff.setMaxElapsedTime(60_000L);
      DeadLetterPublishingRecoverer dlt = new DeadLetterPublishingRecoverer(template,
          (rec, ex) -> new TopicPartition(rec.topic() + ".DLT", -1));
      c.setCommonErrorHandler(new DefaultErrorHandler(dlt, backOff));
      c.setBeanName("ecm-consumer-" + handler.consumerName());
      containers.add(c);
    }
    return new SmartLifecycle() {
      private volatile boolean running;
      @Override public void start() {
        containers.forEach(ConcurrentMessageListenerContainer::start);
        running = true;
        log.info("Started {} Kafka consumer groups", containers.size());
      }
      @Override public void stop() {
        containers.forEach(ConcurrentMessageListenerContainer::stop);
        running = false;
      }
      @Override public boolean isRunning() { return running; }
    };
  }
}
