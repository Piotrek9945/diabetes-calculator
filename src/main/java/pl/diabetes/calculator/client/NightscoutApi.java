package pl.diabetes.calculator.client;

/**
 * Connection settings for Nightscout API v3. The access token is not in the code: it is {@code nightscout.access-token}
 * (environment variable {@code NIGHTSCOUT_ACCESS_TOKEN}), see {@link NightscoutJwtProvider}.
 */
final class NightscoutApi {

    static final String BASE_URL = "http://192.168.1.20:1337";

    private NightscoutApi() {
    }
}
