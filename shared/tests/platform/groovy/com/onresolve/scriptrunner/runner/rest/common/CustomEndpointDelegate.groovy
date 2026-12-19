package com.onresolve.scriptrunner.runner.rest.common

import groovy.transform.TypeChecked

/** Records ScriptRunner endpoint declarations for offline dispatch. */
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
            if (handler.maximumNumberOfParameters == 1) return handler.call(query)
            return handler.call(query, body)
        }
    }

    private final Map<String, Endpoint> routes = new LinkedHashMap<String, Endpoint>()

    void spaceInfo(Map<String, ?> config, Closure<?> handler) {
        register('spaceInfo', config, handler)
    }

    void spaceConfig(Map<String, ?> config, Closure<?> handler) {
        Object verb = config.get('httpMethod')
        if (verb != 'GET' && verb != 'POST') {
            throw new IllegalArgumentException('Unexpected spaceConfig verb: ' + verb)
        }
        registerWithArity('spaceConfig', config, handler, 2, 2)
    }

    void spaceConfigProbe(Map<String, ?> config, Closure<?> handler) {
        if (config.get('httpMethod') != 'GET') {
            throw new IllegalArgumentException('Unexpected spaceConfigProbe verb: ' + config.get('httpMethod'))
        }
        registerWithArity('spaceConfigProbe', config, handler, 2, 2)
    }

    void userMacros(Map<String, ?> config, Closure<?> handler) {
        Object verb = config.get('httpMethod')
        if (verb != 'GET' && verb != 'POST') {
            throw new IllegalArgumentException('Unexpected userMacros verb: ' + verb)
        }
        registerWithArity('userMacros', config, handler, 2, 2)
    }

    void projectConfig(Map<String, ?> config, Closure<?> handler) {
        Object verb = config.get('httpMethod')
        if (verb == 'GET') {
            registerWithArity('projectConfig', config, handler, 1, 1)
        } else if (verb == 'POST') {
            registerWithArity('projectConfig', config, handler, 2, 2)
        } else {
            throw new IllegalArgumentException('Unexpected projectConfig verb: ' + verb)
        }
    }

    protected final void register(String name, Map<String, ?> config, Closure<?> handler) {
        registerWithArity(name, config, handler, 2, 3)
    }

    private void registerWithArity(String name, Map<String, ?> config, Closure<?> handler, int minArity, int maxArity) {
        Object verb = config.get('httpMethod')
        if (!(verb instanceof String) || !(verb ==~ /[A-Z]+/)) {
            throw new IllegalArgumentException('Missing or invalid HTTP verb for ' + name)
        }
        int arity = handler.maximumNumberOfParameters
        if (arity < minArity || arity > maxArity) throw new IllegalArgumentException('Invalid endpoint arity: ' + arity)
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