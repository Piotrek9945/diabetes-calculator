package pl.diabetes.calculator.client;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OkHttp client for Nightscout API v3: adds the JWT bearer header and, on HTTP 401, retries once with a fresh JWT.
 */
@Configuration
public class NightscoutHttpClientConfig {

    static final String AUTHORIZATION = "Authorization";
    private static final String BEARER = "Bearer ";

    static OkHttpClient create(NightscoutJwtProvider jwtProvider) {
        return new OkHttpClient.Builder().addInterceptor(chain -> chain.proceed(withToken(chain.request(),
                                                                                          jwtProvider.getToken())))
                                         .authenticator((route, response) -> {
                                             if (response.priorResponse() != null) {
                                                 return null; // already retried with a fresh JWT, give up
                                             }
                                             String header = response.request()
                                                                     .header(AUTHORIZATION);
                                             if (header != null && header.startsWith(BEARER)) {
                                                 jwtProvider.invalidate(header.substring(BEARER.length()));
                                             }
                                             return withToken(response.request(), jwtProvider.getToken());
                                         })
                                         .build();
    }

    private static Request withToken(Request request, String token) {
        return request.newBuilder()
                      .header(AUTHORIZATION, BEARER + token)
                      .build();
    }

    @Bean
    public OkHttpClient nightscoutHttpClient(NightscoutJwtProvider jwtProvider) {
        return create(jwtProvider);
    }
}
