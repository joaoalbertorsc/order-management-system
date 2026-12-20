package com.ordermanagement.order.service;

import com.ordermanagement.order.config.IdempotencyProperties;
import com.ordermanagement.order.domain.Customer;
import com.ordermanagement.order.domain.Order;
import com.ordermanagement.order.domain.OrderItem;
import com.ordermanagement.order.exception.IdempotencyKeyReusedException;
import com.ordermanagement.order.exception.InvalidOrderException;
import com.ordermanagement.order.messaging.OrderEventPublisher;
import com.ordermanagement.order.validation.OrderValidationRule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class OrderServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-21T12:00:00Z");
    private static final Customer CUSTOMER = new Customer("Ana Souza", "ana@example.com");

    private final OrderValidationRule rule = mock(OrderValidationRule.class);
    private final OrderEventPublisher publisher = mock(OrderEventPublisher.class);
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(List.of(rule), publisher, Clock.fixed(NOW, ZoneOffset.UTC),
                new IdempotencyProperties(Duration.ofHours(24), 1000));
    }

    @Test
    void createsOrderWithComputedTotalAndPublishesIt() {
        List<OrderItem> items = List.of(
                new OrderItem("SKU-1", "Keyboard", 2, new BigDecimal("150.00")),
                new OrderItem("SKU-2", "Mouse", 1, new BigDecimal("79.90")));

        Order order = orderService.createOrder(CUSTOMER, items);

        assertThat(order.id()).isNotBlank();
        assertThat(order.totalAmount()).isEqualByComparingTo("379.90");
        assertThat(order.createdAt()).isEqualTo(NOW);
        verify(rule).validate(order);
        verify(publisher).publishOrderCreated(order);
    }

    @Test
    void doesNotPublishWhenARuleRejectsTheOrder() {
        doThrow(new InvalidOrderException("rejected")).when(rule).validate(any());
        List<OrderItem> items = List.of(new OrderItem("SKU-1", "Keyboard", 1, BigDecimal.TEN));

        assertThatThrownBy(() -> orderService.createOrder(CUSTOMER, items))
                .isInstanceOf(InvalidOrderException.class);
        verify(publisher, never()).publishOrderCreated(any());
    }

    @Test
    void retryWithTheSameKeyReturnsTheFirstOrderWithoutPublishingAgain() {
        List<OrderItem> items = List.of(new OrderItem("SKU-1", "Keyboard", 1, BigDecimal.TEN));

        OrderCreation first = orderService.createOrder(CUSTOMER, items, "key-1");
        OrderCreation retry = orderService.createOrder(CUSTOMER, List.copyOf(items), "key-1");

        assertThat(first.replayed()).isFalse();
        assertThat(retry.replayed()).isTrue();
        assertThat(retry.order()).isEqualTo(first.order());
        verify(publisher, times(1)).publishOrderCreated(any());
    }

    @Test
    void orderIdIsDerivedFromTheKey() {
        List<OrderItem> items = List.of(new OrderItem("SKU-1", "Keyboard", 1, BigDecimal.TEN));
        OrderService restarted = new OrderService(List.of(rule), publisher, Clock.fixed(NOW, ZoneOffset.UTC),
                new IdempotencyProperties(Duration.ofHours(24), 1000));

        String id = orderService.createOrder(CUSTOMER, items, "key-1").order().id();

        // A service that no longer remembers the key still publishes the same id, which the consumers deduplicate
        assertThat(restarted.createOrder(CUSTOMER, items, "key-1").order().id()).isEqualTo(id);
        assertThat(orderService.createOrder(CUSTOMER, items, "key-2").order().id()).isNotEqualTo(id);
    }

    @Test
    void rejectsAKeyReusedForADifferentOrder() {
        orderService.createOrder(CUSTOMER, List.of(new OrderItem("SKU-1", "Keyboard", 1, BigDecimal.TEN)), "key-1");
        List<OrderItem> otherItems = List.of(new OrderItem("SKU-2", "Mouse", 1, BigDecimal.ONE));

        assertThatThrownBy(() -> orderService.createOrder(CUSTOMER, otherItems, "key-1"))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        verify(publisher, times(1)).publishOrderCreated(any());
    }

    @Test
    void aFailedPublishDoesNotUseUpTheKey() {
        List<OrderItem> items = List.of(new OrderItem("SKU-1", "Keyboard", 1, BigDecimal.TEN));
        doThrow(new IllegalStateException("Kafka down")).doNothing().when(publisher).publishOrderCreated(any());

        assertThatThrownBy(() -> orderService.createOrder(CUSTOMER, items, "key-1"))
                .isInstanceOf(IllegalStateException.class);
        OrderCreation retry = orderService.createOrder(CUSTOMER, items, "key-1");

        assertThat(retry.replayed()).isFalse();
        verify(publisher, times(2)).publishOrderCreated(any());
    }

    @Test
    void aForgottenKeyReusedForADifferentOrderDoesNotTakeTheOldOrdersId() {
        OrderService restarted = new OrderService(List.of(rule), publisher, Clock.fixed(NOW, ZoneOffset.UTC),
                new IdempotencyProperties(Duration.ofHours(24), 1000));
        String id = orderService.createOrder(
                CUSTOMER, List.of(new OrderItem("SKU-1", "Keyboard", 1, BigDecimal.TEN)), "key-1").order().id();

        OrderCreation other = restarted.createOrder(
                CUSTOMER, List.of(new OrderItem("SKU-2", "Mouse", 1, BigDecimal.ONE)), "key-1");

        // With the same id, the processing-service would drop this order as a duplicate
        assertThat(other.order().id()).isNotEqualTo(id);
    }

    @Test
    void simultaneousRequestsWithTheSameKeyPublishOnce() throws Exception {
        List<OrderItem> items = List.of(new OrderItem("SKU-1", "Keyboard", 1, BigDecimal.TEN));
        CountDownLatch publishing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            publishing.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(publisher).publishOrderCreated(any());

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<OrderCreation> first = executor.submit(() -> orderService.createOrder(CUSTOMER, items, "key-1"));
            assertThat(publishing.await(5, TimeUnit.SECONDS)).isTrue();
            Future<OrderCreation> second = executor.submit(() -> orderService.createOrder(CUSTOMER, items, "key-1"));
            // The second request must wait for the first one instead of publishing too
            assertThatThrownBy(() -> second.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();

            assertThat(first.get(5, TimeUnit.SECONDS).replayed()).isFalse();
            assertThat(second.get(5, TimeUnit.SECONDS).replayed()).isTrue();
            assertThat(second.get().order()).isEqualTo(first.get().order());
        }
        verify(publisher, times(1)).publishOrderCreated(any());
    }
}
