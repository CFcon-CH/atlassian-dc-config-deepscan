/*
 * ExportLog: kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines everything below this comment into
 * both endpoints, at their `// @include` line, and writes the deployable
 * result under dist/. Edit the code here, never in dist/, and regenerate.
 */

/* The export log: one small entry per exported project or space, so every
 * administrator sees what was exported, when, by whom and where, in any browser
 * and without a request to Confluence. The entries live in the application's own
 * settings store (SAL PluginSettings, global scope), which every node of a Data
 * Center cluster reads from the same database. There is one entry per item rather
 * than one list: two administrators exporting at the same time write different
 * keys, so neither can overwrite the other's entry.
 *
 * The log is a record of exports, not of what Confluence holds today. A page or an
 * overview row deleted later is still in the log; the overview check of the export
 * form reads the overview itself and is the one to trust for the current state.
 *
 * This class names no platform type. The settings store is resolved by name and
 * called by name, through a locator the endpoint passes in, so the class stays
 * testable offline and a store this instance does not provide is a reported
 * failure, never a broken endpoint. NOT YET MEASURED on an instance: that SAL's
 * PluginSettingsFactory resolves from a ScriptRunner endpoint here, and that its
 * global settings take these keys. The settings key is kept to 100 characters or
 * fewer because the key columns of the settings tables are not measured either;
 * an item key that would make it longer is stored under its SHA-256, and the entry
 * still names the real key. */
class ExportLog {
    static final String FACTORY = 'com.atlassian.sal.api.pluginsettings.PluginSettingsFactory'
    static final String PREFIX = 'cfcon.cfgexport.'
    static final int MAX_KEY = 100
    static final int MAX_FAILURES_SHOWN = 5

    static String settingsKey(String product, String itemKey) {
        String plain = PREFIX + product + '.' + itemKey
        if (plain.length() <= MAX_KEY) { return plain }
        byte[] digest = java.security.MessageDigest.getInstance('SHA-256').digest(itemKey.getBytes('UTF-8'))
        return PREFIX + product + '.h.' + digest.encodeHex().toString()
    }

    static String stamp() {
        return java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
            .format(java.time.format.DateTimeFormatter.ofPattern('yyyy-MM-dd HH:mm')) + ' UTC'
    }

    /* Resolve the factory type by name through the given class loaders, ask the
     * locator for that component, then for its global settings. */
    static Map<String, Object> open(List<ClassLoader> loaders, Closure locate) {
        Class factoryType = null
        List<String> misses = new ArrayList<String>()
        Iterator<ClassLoader> loadersCursor = loaders.iterator()
        while (loadersCursor.hasNext()) {
            ClassLoader loader = loadersCursor.next()
            if (loader == null) { continue }
            try {
                factoryType = Class.forName(FACTORY, true, loader)
                break
            } catch (Throwable error) {
                misses.add(error.getClass().getSimpleName())
            }
        }
        if (factoryType == null) {
            return [ok: false, error: 'The settings store type ' + FACTORY + ' is not visible from this script (' +
                misses.join(', ') + ').'] as Map<String, Object>
        }
        Object factory
        try {
            factory = locate.call(factoryType)
        } catch (Throwable error) {
            return [ok: false, error: 'The settings store could not be obtained: ' + why(error)] as Map<String, Object>
        }
        if (factory == null) {
            return [ok: false, error: 'The settings store resolved to no component.'] as Map<String, Object>
        }
        try {
            Object settings = InvokerHelper.invokeMethod(factory, 'createGlobalSettings', null)
            if (settings == null) {
                return [ok: false, error: 'The settings store returned no global settings.'] as Map<String, Object>
            }
            return [ok: true, settings: settings] as Map<String, Object>
        } catch (Throwable error) {
            return [ok: false, error: 'The global settings could not be opened: ' + why(error)] as Map<String, Object>
        }
    }

    static Map<String, Object> entry(String product, String itemKey, String exportedAt, String by,
                                     Map<String, Object> target) {
        Map<String, Object> out = new LinkedHashMap<String, Object>()
        out.put('v', Integer.valueOf(1))
        out.put('product', product)
        out.put('key', itemKey)
        out.put('exportedAt', exportedAt)
        out.put('by', by)
        Iterator<String> fieldCursor = (['target', 'spaceKey', 'pageId', 'title', 'parentPageId', 'parentTitle']).iterator()
        while (fieldCursor.hasNext()) {
            String field = fieldCursor.next()
            Object value = target.get(field)
            out.put(field, value == null ? null : value.toString())
        }
        return out
    }

    /* A stored value that is absent is "not in the log". A value that is there and
     * cannot be read, or names another item, is refused: it is not "not exported". */
    static Map<String, Object> decode(Object stored, String product, String itemKey) {
        if (stored == null || (stored instanceof String && ((String) stored).isEmpty())) { return null }
        if (!(stored instanceof String)) {
            throw new IllegalArgumentException('the stored value is not text but ' + stored.getClass().getSimpleName() + '.')
        }
        Object parsed
        try {
            parsed = new groovy.json.JsonSlurper().parseText((String) stored)
        } catch (Exception error) {
            throw new IllegalArgumentException('the stored value is not valid JSON.')
        }
        if (!(parsed instanceof Map)) { throw new IllegalArgumentException('the stored value is not an entry.') }
        Map<String, Object> found = (Map<String, Object>) parsed
        if (product != found.get('product') || itemKey != found.get('key')) {
            throw new IllegalArgumentException('the stored entry names another item.')
        }
        return found
    }

    /* Write one entry and read it back. Only an entry seen again is "recorded". */
    static Map<String, Object> write(Object settings, String product, String itemKey, Map<String, Object> logEntry) {
        String key = settingsKey(product, itemKey)
        try {
            InvokerHelper.invokeMethod(settings, 'put', [key, JsonOutput.toJson(logEntry)] as Object[])
        } catch (Throwable error) {
            return [state: 'failed', reason: 'The export log could not be written: ' + why(error)] as Map<String, Object>
        }
        try {
            Map<String, Object> back = decode(InvokerHelper.invokeMethod(settings, 'get', key), product, itemKey)
            if (back == null || back.get('exportedAt') != logEntry.get('exportedAt')) {
                return [state: 'unknown', reason: 'The export log entry was written but not seen again on reading it back.'] as Map<String, Object>
            }
            return [state: 'recorded', entry: back, label: label(back), detail: detail(back)] as Map<String, Object>
        } catch (Throwable error) {
            return [state: 'unknown', reason: 'The export log entry was written but could not be read back: ' + why(error)] as Map<String, Object>
        }
    }

    /* One read per item. Failures are collected, never folded into "not exported". */
    static Map<String, Object> read(Object settings, String product, List<String> itemKeys) {
        Map<String, Map<String, Object>> entries = new LinkedHashMap<String, Map<String, Object>>()
        List<String> failures = new ArrayList<String>()
        Iterator<String> itemKeysCursor = itemKeys.iterator()
        while (itemKeysCursor.hasNext()) {
            String itemKey = itemKeysCursor.next()
            if (itemKey == null) { continue }
            try {
                Map<String, Object> found = decode(InvokerHelper.invokeMethod(settings, 'get', settingsKey(product, itemKey)), product, itemKey)
                if (found != null) { entries.put(itemKey, found) }
            } catch (IllegalArgumentException refusal) {
                failures.add(itemKey + ': ' + refusal.getMessage())
            } catch (Throwable error) {
                failures.add(itemKey + ': ' + why(error))
            }
        }
        return [entries: entries, failures: failures] as Map<String, Object>
    }

    /* Mark picker rows in place and return any read failures as one warning. */
    static String markRows(Object settings, String product, String noun, List<Map<String, String>> rows) {
        List<String> keys = new ArrayList<String>()
        Iterator<Map<String, String>> keyCursor = rows.iterator()
        while (keyCursor.hasNext()) {
            keys.add(keyCursor.next().get('key'))
        }
        Map<String, Object> logRead = read(settings, product, keys)
        Map<String, Map<String, Object>> entries = (Map<String, Map<String, Object>>) logRead.get('entries')
        Iterator<Map<String, String>> rowCursor = rows.iterator()
        while (rowCursor.hasNext()) {
            Map<String, String> row = rowCursor.next()
            Map<String, Object> logEntry = entries.get(row.get('key'))
            if (logEntry != null) {
                row.put('logLabel', label(logEntry))
                row.put('logDetail', detail(logEntry))
            }
        }
        return failureLine((List<String>) logRead.get('failures'), noun)
    }

    /* The failures of a read in one sentence, the first few named. */
    static String failureLine(List<String> failures, String noun) {
        if (failures.isEmpty()) { return null }
        List<String> shown = failures.size() > MAX_FAILURES_SHOWN ? failures.subList(0, MAX_FAILURES_SHOWN) : failures
        return 'The export log could not be read for ' + failures.size() + ' ' + noun + '(s), so they are not marked ' +
            'even if they were exported: ' + shown.join('; ') + (failures.size() > shown.size() ? '; ...' : '')
    }

    static String label(Map<String, Object> logEntry) {
        String stamp = text(logEntry.get('exportedAt'))
        String day = stamp == null ? '?' : (stamp.length() >= 10 ? stamp.substring(0, 10) : stamp)
        String parent = text(logEntry.get('parentTitle'))
        return 'exported ' + day + ' to ' + (text(logEntry.get('spaceKey')) ?: '?') + (parent == null ? '' : ' / ' + parent)
    }

    static String detail(Map<String, Object> logEntry) {
        String target = text(logEntry.get('target'))
        String parent = text(logEntry.get('parentTitle'))
        return 'Exported ' + (text(logEntry.get('exportedAt')) ?: 'at an unknown time') +
            ' by ' + (text(logEntry.get('by')) ?: 'an unknown user') + ' to ' +
            (target == null ? '' : target + ', ') + 'space ' + (text(logEntry.get('spaceKey')) ?: '?') +
            ', page "' + (text(logEntry.get('title')) ?: '?') + '"' +
            (parent == null ? '' : ' under "' + parent + '"') +
            '. From the export log of this instance; the overview check reads the overview itself.'
    }

    private static String text(Object value) {
        if (value == null) { return null }
        String out = value.toString().trim()
        return out.isEmpty() ? null : out
    }

    private static String why(Throwable error) {
        String message = error.getMessage()
        return error.getClass().getSimpleName() + (message == null || message.isEmpty() ? '' : ': ' + message)
    }
}
