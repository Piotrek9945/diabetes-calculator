package pl.diabetes.calculator.client;

import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class HomeAssistantClientTest {

    private final HomeAssistantClient client = new HomeAssistantClient("test-webhook");

    @Test
    void notificationMessageIsUtf8EncodedWhateverTheDefaultCharset() {
        String url = client.notificationUrl("Nie podałeś bolusa żółć");

        assertThat(url).endsWith("?message=Nie+poda%C5%82e%C5%9B+bolusa+%C5%BC%C3%B3%C5%82%C4%87");
    }

    @Test
    void lineBreaksBecomeASeparatorBecauseTheWebhookRejectsThem() {
        String url = client.notificationUrl("⏰ Przypomnienie o podaniu insuliny\r\n\r\nPodaj: 1 IU\r\n");

        assertThat(URLDecoder.decode(url.substring(url.indexOf("?message=") + 9), StandardCharsets.UTF_8))
                .isEqualTo("⏰ Przypomnienie o podaniu insuliny | Podaj: 1 IU");
        assertThat(url).doesNotContain("%0D").doesNotContain("%0A");
    }

    @Test
    void tagAndTimeoutAreQueryParameters() {
        String url = client.notificationUrl("Test", "meal_list", 1800);

        assertThat(url).endsWith("?message=Test&tag=meal_list&timeout=1800");
        assertThat(client.notificationUrl("Test", "infusion_set", 0)).endsWith("&tag=infusion_set");
    }
}
