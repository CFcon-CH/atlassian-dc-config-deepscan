package com.onresolve.scriptrunner.runner.rest.common

import groovy.transform.TypeChecked

/** Records the two- and three-argument ScriptRunner endpoint declarations for offline dispatch. */
@TypeChecked
abstract class CustomEndpointDelegate extends Script {
    static final class Endpoint {
        final Map<String, ?> config
        final Closure<?> handler

        Endpoint(Map<String, ?> config, Closure<?> handler) {
            this.config = Collections.unmodifiableMap(new LinkedHashMap<String, Object>(config))
            this.handler = handler
        }

        Object dispatch(Object query, String body, Object request) {
            if (handler.maximumNumberOfParameters == 3) return handler.call(query, body, request)
            return handler.call(query, body)
        }
    }

    private final Map<String, Endpoint> routes = new LinkedHashMap<String, Endpoint>()

    void spaceInfo(Map<String, ?> config, Closure<?> handler) {
        register('spaceInfo', config, handler)
    }

    protected final void register(String name, Map<String, ?> config, Closure<?> handler) {
        Object verb = config.get('httpMethod')
        if (!(verb instanceof String) || !(verb ==~ /[A-Z]+/)) {
            throw new IllegalArgumentException('Missing or invalid HTTP verb for ' + name)
        }
        int arity = handler.maximumNumberOfParameters
        if (arity != 2 && arity != 3) throw new IllegalArgumentException('Invalid endpoint arity: ' + arity)
        String key = name + ' ' + verb
        if (routes.containsKey(key)) throw new IllegalArgumentException('Duplicate route: ' + key)
        routes.put(key, new Endpoint(config, handler))
    }

    Endpoint route(String name, String verb) {
        String key = name + ' ' + verb
        Endpoint endpoint = routes.get(key)
        if (endpoint == null) throw new IllegalArgumentException('No route: ' + key)
        return endpoint
    }

    Set<String> routeKeys() {
        return Collections.unmodifiableSet(routes.keySet())
    }
}