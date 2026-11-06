package tradeexchange.exchangeservice.fix.publisher;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** FIX text must be plain ASCII, or the receiver's checksum fails and it drops the whole message. */
class OrderStatusPublisherTest {

    @Test
    void textIsSentAsPlainAscii() {
        assertThat(OrderStatusPublisher.text("Cannot fully fill — FOK rejected").getValue())
                .isEqualTo("Cannot fully fill - FOK rejected");
        assertThat(OrderStatusPublisher.text("café ±10% – ok").getValue())
                .isEqualTo("cafe 10% - ok");
        assertThat(OrderStatusPublisher.text(null).getValue()).isEmpty();
    }

    @Test
    void ordinaryReasonsAreUnchanged() {
        String reason = "Price 150 is more than 10% away from the last trade 200 (allowed 180 to 220)";
        assertThat(OrderStatusPublisher.text(reason).getValue()).isEqualTo(reason);
    }
}
