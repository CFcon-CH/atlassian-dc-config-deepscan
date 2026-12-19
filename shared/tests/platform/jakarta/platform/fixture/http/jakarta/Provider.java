package platform.fixture.http.jakarta;

import java.util.Map;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.RuntimeDelegate;
import platform.fixture.http.Recording;
import platform.fixture.http.RestFixture;

public final class Provider implements RestFixture {
    private static final class Query extends Recording.Parameters implements MultivaluedMap<String, String> {
        Query(Map<String, String> parameters) { super(parameters); }
    }

    public Object query(Map<String, String> parameters) { return new Query(parameters); }
    public Class<?> responseType() { return Response.class; }

    public Reply snapshot(Object response) {
        Response typed = Response.class.cast(response);
        return new Reply(typed.getStatus(), typed.getEntity(), typed.getHeaderString("Content-Type"),
                typed.getHeaderString("Content-Disposition"));
    }

    public AutoCloseable install() {
        RuntimeDelegate previous = RuntimeDelegate.getInstance();
        RuntimeDelegate.setInstance(new RuntimeDelegate() {
            public Response.ResponseBuilder createResponseBuilder() { return new Builder(); }
        });
        return () -> RuntimeDelegate.setInstance(previous);
    }

    public static final class Builder extends Response.ResponseBuilder {
        private final Recording values = new Recording();
        public Builder status(int value) { values.status = value; return this; }
        public Builder entity(Object value) { values.entity = value; return this; }
        public Builder type(String value) { return header("Content-Type", value); }
        public Builder header(String key, Object value) { values.headers.put(key, value); return this; }

        public Response build() {
            int status = values.status;
            Object entity = values.entity;
            Map<String, Object> headers = Map.copyOf(values.headers);
            return new Response() {
                public int getStatus() { return status; }
                public Object getEntity() { return entity; }
                public String getHeaderString(String name) {
                    Object value = headers.get(name);
                    return value == null ? null : value.toString();
                }
            };
        }
    }
}