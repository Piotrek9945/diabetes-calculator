package pl.diabetes.calculator.cache;


import org.mockito.Mockito;
import org.mockito.exceptions.misusing.CannotVerifyStubOnlyMock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import pl.diabetes.calculator.client.NightscoutWriteClient;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@TestConfiguration
public class MockedNightscoutWriteClientConfig {

    @Bean
    NightscoutWriteClient nightscoutWriteClient() {
        NightscoutWriteClient mockClient = Mockito.mock(NightscoutWriteClient.class);
        doThrow(new CannotVerifyStubOnlyMock("")).when(mockClient)
                                                 .addCarb(any(), any(), any());
        return mockClient;
    }
}
