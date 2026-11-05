package banking.orderservice.service;

import banking.orderservice.dto.request.PlaceOrderRequest;
import banking.orderservice.dto.response.OrderResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface OrderService {
    OrderResponse placeOrder(PlaceOrderRequest request);

    OrderResponse getOrder(UUID orderId);

    Page<OrderResponse> getOrdersByUser(UUID userId, Pageable pageable);

    OrderResponse cancelOrder(UUID orderId);
}