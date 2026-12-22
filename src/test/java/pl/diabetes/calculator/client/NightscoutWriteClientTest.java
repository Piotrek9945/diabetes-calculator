package pl.diabetes.calculator.client;

import org.junit.jupiter.api.Test;
import org.mockito.exceptions.misusing.CannotVerifyStubOnlyMock;
import org.springframework.beans.factory.annotation.Autowired;
import pl.diabetes.calculator.BaseTest;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class NightscoutWriteClientTest extends BaseTest {

    @Autowired
    private NightscoutWriteClient nightscoutWriteClient;

    @Test
    void willNotWriteToDatabaseWhenNotProdProfile() {
        // when
        assertThatThrownBy(() -> {
            nightscoutWriteClient.addCarb(1, 0, "");
        }).isInstanceOf(CannotVerifyStubOnlyMock.class);

    }

}
