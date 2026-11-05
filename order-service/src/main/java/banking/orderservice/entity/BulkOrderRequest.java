package banking.orderservice.entity;

import banking.orderservice.dto.request.PlaceOrderRequest;

import java.util.List;

public record BulkOrderRequest(List<PlaceOrderRequest> orders) {}