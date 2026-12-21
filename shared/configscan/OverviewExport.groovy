/*
 * OverviewExport: kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines everything below this comment into
 * both endpoints, at their `// @include` line, and writes the deployable
 * result under dist/. Edit the code here, never in dist/, and regenerate.
 */

class OverviewExport {
    static Map maintain(String product, String parentId, String pageId, String title, String space, String label,
                        List<Map<String, String>> sections, Closure reader, Closure writer) {
        if (!parentId) { return [state: 'skipped', reason: 'No overview page was selected.'] }
        String stage = 'read'
        try {
            Map page = (Map) reader.call()
            Object pageVersion = page.version
            if (page.ok != Boolean.TRUE || page.id != parentId || page.spaceKey != space || page.title == null ||
                !(pageVersion instanceof Number) || ((Number) pageVersion).intValue() < 1 || page.storage == null || parentId == pageId) {
                return [state: 'failed', reason: 'Overview identity, body or version could not be confirmed. ' + (page.error ?: '')]
            }
            String merged = ConfigOverview.upsert(page.storage.toString(), product, pageId, title, space, label, sections)
            stage = 'write'
            Map saved
            try { saved = (Map) writer.call(page, merged) }
            catch (Exception error) { saved = [ok: false, error: Cx.errorDetail(error)] }
            if (saved.refused == Boolean.TRUE) { return [state: 'failed', reason: 'Overview write was refused: ' + (saved.error ?: 'write refused')] }
            stage = 'verify'
            Map measured = (Map) reader.call()
            Object measuredVersion = measured.version
            if (measured.ok != Boolean.TRUE || measured.id != parentId || measured.spaceKey != space ||
                !(measuredVersion instanceof Number) || ((Number) measuredVersion).intValue() <= ((Number) pageVersion).intValue() ||
                !ConfigOverview.confirmed(measured.storage as String, product, pageId, title, space, label, sections)) {
                return [state: 'unknown', reason: 'Overview row could not be confirmed after the write. ' + (saved.error ?: '')]
            }
            [state: 'updated', reason: null, pageId: parentId, pageVersion: measured.version]
        } catch (Exception error) {
            [state: stage == 'verify' ? 'unknown' : 'failed', reason: 'Overview ' + stage + ': ' + Cx.errorDetail(error)]
        }
    }
    /* Same stages as maintain, but for all missing rows at once: one merged body, ONE save, so a parent with many
     * children holds one optimistic-lock window instead of one per row. Each added row is still confirmed on its
     * own after the readback. Every entry gets a result, also when nothing was written. */
    static Map rebuild(String product, String parentId, String space, List<Map<String, Object>> entries,
                       Closure reader, Closure writer) {
        String stage = 'read'
        List<Map<String, Object>> results = untouched(entries, 'Nothing was written: the overview was not updated.')
        try {
            Map page = (Map) reader.call()
            Object pageVersion = page.version
            if (page.ok != Boolean.TRUE || page.id != parentId || page.spaceKey != space || page.title == null ||
                !(pageVersion instanceof Number) || ((Number) pageVersion).intValue() < 1 || page.storage == null) {
                return [state: 'failed', reason: 'Overview identity, body or version could not be confirmed. ' + (page.error ?: ''), results: results]
            }
            Map<String, Object> merged = ConfigOverview.rebuild(page.storage.toString(), product, space, entries)
            results = (List<Map<String, Object>>) merged.results
            if (((Number) merged.added).intValue() == 0) {
                return [state: 'unchanged', reason: null, pageId: parentId, pageVersion: pageVersion, results: results]
            }
            stage = 'write'
            Map saved
            try { saved = (Map) writer.call(page, merged.body) }
            catch (Exception error) { saved = [ok: false, error: Cx.errorDetail(error)] }
            if (saved.refused == Boolean.TRUE) {
                mark(results, 'added', 'skipped', 'The overview write was refused.')
                return [state: 'failed', reason: 'Overview write was refused: ' + (saved.error ?: 'write refused'), results: results]
            }
            stage = 'verify'
            Map measured = (Map) reader.call()
            Object measuredVersion = measured.version
            boolean saveSeen = measured.ok == Boolean.TRUE && measured.id == parentId && measured.spaceKey == space &&
                measuredVersion instanceof Number && ((Number) measuredVersion).intValue() > ((Number) pageVersion).intValue()
            int unconfirmed = 0
            for (int i = 0; i < results.size(); i++) {
                Map<String, Object> result = results.get(i)
                Map<String, Object> entry = entries.get(i)
                if (result.get('result') != 'added') { continue }
                if (!saveSeen || !ConfigOverview.confirmed(measured.storage as String, product, (String) entry.get('id'),
                        (String) entry.get('title'), space, (String) entry.get('label'), (List<Map<String, String>>) entry.get('sections'))) {
                    result.put('result', 'unconfirmed')
                    result.put('reason', 'The row could not be confirmed after the write.')
                    unconfirmed++
                }
            }
            if (unconfirmed > 0) {
                return [state: 'unknown', reason: 'Overview rows could not be confirmed after the write. ' + (saved.error ?: ''),
                        pageId: parentId, pageVersion: measuredVersion, results: results]
            }
            [state: 'updated', reason: null, pageId: parentId, pageVersion: measuredVersion, results: results]
        } catch (Exception error) {
            /* After the save was sent, an added row is unconfirmed, never "not written". */
            mark(results, 'added', stage == 'verify' ? 'unconfirmed' : 'skipped', 'Overview ' + stage + ': ' + Cx.errorDetail(error))
            [state: stage == 'verify' ? 'unknown' : 'failed', reason: 'Overview ' + stage + ': ' + Cx.errorDetail(error), results: results]
        }
    }
    static List<Map<String, Object>> untouched(List<Map<String, Object>> entries, String reason) {
        List<Map<String, Object>> results = []
        Iterator<Map<String, Object>> entriesCursor = entries.iterator()
        while (entriesCursor.hasNext()) {
            Map<String, Object> entry = entriesCursor.next()
            results.add([pageId: entry.get('id'), title: entry.get('title'), result: 'skipped', reason: reason] as Map<String, Object>)
        }
        results
    }
    static void mark(List<Map<String, Object>> results, String from, String to, String reason) {
        Iterator<Map<String, Object>> resultsCursor = results.iterator()
        while (resultsCursor.hasNext()) {
            Map<String, Object> result = resultsCursor.next()
            if (result.get('result') == from) { result.put('result', to); result.put('reason', reason) }
        }
    }
    /* Per-result totals for the endpoint response; a result value nobody counted would vanish from the summary. */
    static Map<String, Integer> counts(List<Map<String, Object>> pages) {
        Map<String, Integer> totals = [added: 0, present: 0, skipped: 0, unread: 0, unconfirmed: 0]
        Iterator<Map<String, Object>> pagesCursor = pages.iterator()
        while (pagesCursor.hasNext()) {
            Map<String, Object> page = pagesCursor.next()
            String result = String.valueOf(page.get('result'))
            totals.put(result, (totals.get(result) ?: 0) + 1)
        }
        totals
    }
    /* The answer of an overview rebuild. The rebuild results are merged into the
     * parsed child pages first, so every page reports what happened to it. `where`
     * names the target, the parent, its children and whether that list was cut,
     * in the order the answer carries them; a rebuild is complete only when the
     * list was not cut and every child page was read. */
    static Map<String, Object> rebuildAnswer(Map<String, Object> where, Map rebuild,
                                             List<Map<String, Object>> parsedPages, List<Map<String, Object>> pages) {
        List<Map<String, Object>> results = (List<Map<String, Object>>) rebuild.get('results')
        for (int i = 0; i < parsedPages.size(); i++) {
            parsedPages.get(i).putAll(results.get(i))
        }
        Map<String, Integer> totals = counts(pages)
        Map<String, Object> payload = new LinkedHashMap<String, Object>()
        payload.put('ok', Boolean.TRUE)
        payload.put('action', 'rebuild-overview')
        payload.putAll(where)
        payload.put('complete', Boolean.valueOf(where.get('truncated') != Boolean.TRUE && totals.get('unread') == 0))
        payload.put('overview', [state: rebuild.get('state'), reason: rebuild.get('reason'),
            pageVersion: rebuild.get('pageVersion')])
        payload.put('pages', pages)
        payload.put('counts', totals)
        payload
    }
}
