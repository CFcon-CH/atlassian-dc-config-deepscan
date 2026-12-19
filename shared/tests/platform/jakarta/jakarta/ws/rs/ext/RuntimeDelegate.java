package jakarta.ws.rs.ext;

import jakarta.ws.rs.core.Response;

public abstract class RuntimeDelegate {
    private static RuntimeDelegate instance;

    public static RuntimeDelegate getInstance() { return instance; }
    public static void setInstance(RuntimeDelegate provider) { instance = provider; }

    public abstract Response.ResponseBuilder createResponseBuilder();
}