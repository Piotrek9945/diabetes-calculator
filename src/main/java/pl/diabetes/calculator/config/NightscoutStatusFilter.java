package pl.diabetes.calculator.config;

import jakarta.servlet.*;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.client.NightscoutReadClient;

import java.io.IOException;

@Component
@RequiredArgsConstructor
@Order(1)
public class NightscoutStatusFilter implements Filter {

    private final NightscoutReadClient nightscoutClient;

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (nightscoutClient.getNightscoutStatus()) {
            chain.doFilter(request, response);
        }
    }
}
