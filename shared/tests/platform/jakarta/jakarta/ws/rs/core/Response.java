package jakarta.ws.rs.core;

import jakarta.ws.rs.ext.RuntimeDelegate;

public abstract class Response {
    public static ResponseBuilder ok(Object entity) {
        return status(200).entity(entity);
    }
    public static ResponseBuilder status(int status) {
        return RuntimeDelegate.getInstance().createResponseBuilder().status(status);
    }

    public abstract int getStatus();
    public abstract Object getEntity();
    public abstract String getHeaderString(String name);

    public abstract static class ResponseBuilder {
        public abstract Response build();
        public abstract ResponseBuilder status(int status);
        public abstract ResponseBuilder entity(Object entity);
        public abstract ResponseBuilder type(String type);
        public abstract ResponseBuilder header(String name, Object value);
    }
}