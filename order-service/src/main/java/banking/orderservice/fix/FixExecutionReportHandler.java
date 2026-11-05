package banking.orderservice.fix;

import banking.orderservice.service.OrderSettlementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import quickfix.FieldNotFound;
import quickfix.Message;
import quickfix.SessionID;
import quickfix.field.*;
import quickfix.fix44.ExecutionReport;
import quickfix.fix44.OrderCancelReject;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Translates FIX messages from the exchange into settlement actions.
 * Fills are applied one by one using LastQty/LastPx, so partial fills reach the portfolio
 * immediately rather than only when the whole order completes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FixExecutionReportHandler {

    private final OrderSettlementService settlement;

    public void handle(Message message, SessionID sessionId) {
        try {
            if (message instanceof ExecutionReport report) {
                handleExecutionReport(report);
            } else if (message instanceof OrderCancelReject reject) {
                UUID orderId = parseOrderId(reject.getString(OrigClOrdID.FIELD));
                if (orderId != null) {
                    settlement.onCancelRejected(orderId, text(reject));
                }
            }
        } catch (Exception e) {
            // never let an exception escape into QuickFIX/J's session thread
            log.error("Failed to process {} from exchange: {}", message.getClass().getSimpleName(), e.getMessage(), e);
        }
    }

    private void handleExecutionReport(ExecutionReport report) throws FieldNotFound {
        // cancel confirmations carry the cancel request's id in ClOrdID and ours in OrigClOrdID
        String rawId = report.isSetField(OrigClOrdID.FIELD)
                ? report.getString(OrigClOrdID.FIELD)
                : report.getString(ClOrdID.FIELD);
        UUID orderId = parseOrderId(rawId);
        if (orderId == null) return;

        char execType = report.getChar(ExecType.FIELD);
        switch (execType) {
            case ExecType.NEW -> log.debug("Order {} acknowledged by exchange", orderId);

            case ExecType.PARTIAL_FILL, ExecType.FILL, ExecType.TRADE -> settlement.onFill(
                    orderId,
                    report.getString(ExecID.FIELD),
                    BigDecimal.valueOf(report.getDouble(LastQty.FIELD)),
                    BigDecimal.valueOf(report.getDouble(LastPx.FIELD)),
                    // the exchange's fee for this fill (absolute amount); absent = no fee
                    report.isSetField(Commission.FIELD)
                            ? BigDecimal.valueOf(report.getDouble(Commission.FIELD))
                            : BigDecimal.ZERO);

            case ExecType.CANCELED, ExecType.EXPIRED -> settlement.onCancelled(orderId, text(report));

            case ExecType.REJECTED -> settlement.onRejected(orderId,
                    report.isSetField(Text.FIELD) ? report.getString(Text.FIELD) : "Rejected by exchange");

            default -> log.info("Ignoring ExecType {} for order {}", execType, orderId);
        }
    }

    private static UUID parseOrderId(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            log.warn("Report for non-UUID order id '{}' ignored", raw);
            return null;
        }
    }

    private static String text(Message m) {
        try {
            return m.isSetField(Text.FIELD) ? m.getString(Text.FIELD) : null;
        } catch (FieldNotFound e) {
            return null;
        }
    }
}
