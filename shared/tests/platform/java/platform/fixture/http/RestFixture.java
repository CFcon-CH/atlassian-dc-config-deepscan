package platform.fixture.http;

import java.util.Map;

/** Namespace-neutral request/response boundary used by the Groovy suite. */
public interface RestFixture {
    record Reply(int status, Object entity, String type, String disposition) {}

    Object query(Map<String, String> parameters);
    Class<?> responseType();
    Reply snapshot(Object response);
    AutoCloseable install();
}