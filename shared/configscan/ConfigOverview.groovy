/*
 * ConfigOverview: kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines everything below this comment into
 * both endpoints, at their `// @include` line, and writes the deployable
 * result under dist/. Edit the code here, never in dist/, and regenerate.
 */

class ConfigOverview {
    static String prefix(String product) { 'cfcon-overview-' + product + '-' }
    static String anchor(String name) {
        '<ac:structured-macro ac:name="anchor"><ac:parameter ac:name="">' + Cx.esc(name) +
            '</ac:parameter></ac:structured-macro>'
    }
    static String marker(String product, String part) { '<p>' + anchor(prefix(product) + part) + '</p>' }
    static String encode(String key) { Base64.urlEncoder.withoutPadding().encodeToString(key.getBytes('UTF-8')) }
    static Map<String, String> section(Map node, int index, String label, String count) {
        String key = Cx.str(node, 'kind', 'section-' + index)
        [key: key, column: Pc.humanKind(key, null), label: label,
         anchor: 'cfcon-config-section-' + encode(key), count: count]
    }
    static java.util.regex.Pattern anchors(String namePattern) {
        java.util.regex.Pattern.compile('(?s)(?:<p\\b[^>]*>\\s*)?<ac:structured-macro\\b(?=[^>]*\\bac:name="anchor")[^>]*>\\s*' +
            '<ac:parameter\\b[^>]*>\\s*(' + namePattern + ')\\s*</ac:parameter>\\s*</ac:structured-macro>(?:\\s*</p>)?')
    }
    static List<Map<String, Object>> matches(String body, String namePattern) {
        List<Map<String, Object>> result = []
        def matcher = anchors(namePattern).matcher(body)
        while (matcher.find()) { result.add([start: matcher.start(), end: matcher.end(), name: matcher.group(1)]) }
        result
    }
    static String attr(String markup, String name) {
        def matcher = java.util.regex.Pattern.compile('(?:^|\\s)' + java.util.regex.Pattern.quote(name) + '\\s*=\\s*"([^"]*)"').matcher(markup)
        if (!matcher.find()) { return null }
        decode(matcher.group(1))
    }
    /* Inverse of Cx.esc, named and numeric, so text an editor re-serialised still reads as written. */
    static String decode(String markup) {
        Map<String, String> entities = [amp: '&', lt: '<', gt: '>', quot: '"', apos: "'"]
        markup.replaceAll(/&(#(?:x[0-9a-fA-F]+|[0-9]+)|amp|lt|gt|quot|apos);/) { String encoded, String entity ->
            if (entities.containsKey(entity)) { return entities.get(entity) }
            boolean hex = entity.startsWith('#x')
            new String(Character.toChars(Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10)))
        }
    }
    static String text(String cell) { Cx.plainText(anchors('[^<]*').matcher(cell).replaceAll('')) }
    static Map<String, String> rowIdentity(List<String> cells, String product, String space) {
        List<Map<String, Object>> marks = matches(cells.get(0), java.util.regex.Pattern.quote(prefix(product) + 'row-') + '[0-9]+')
        def resource = java.util.regex.Pattern.compile('<ri:page\\b[^>]*/>').matcher(cells.get(0))
        if (marks.size() != 1 || !resource.find()) { throw new IllegalArgumentException('the row anchor or page link is missing or ambiguous.') }
        String target = resource.group()
        if (resource.find()) { throw new IllegalArgumentException('the row has multiple page targets.') }
        String title = attr(target, 'ri:content-title')
        /* ri:space-key is optional in storage format; omitted (or empty) means the containing page's space. */
        String linkSpace = attr(target, 'ri:space-key') ?: space
        if (!title) { throw new IllegalArgumentException('the page link has no ri:content-title.') }
        String name = (String) marks.get(0).name
        [id: name.substring((prefix(product) + 'row-').length()), title: title, space: linkSpace]
    }
    /* Row errors name the position and anchor, so an admin can find the cell to fix. */
    static IllegalArgumentException rowError(int position, List<String> cells, String product, String reason) {
        List<Map<String, Object>> marks = matches(cells.get(0), java.util.regex.Pattern.quote(prefix(product) + 'row-') + '[0-9]+')
        new IllegalArgumentException('Overview row ' + position + (marks.size() == 1 ? ' (' + marks.get(0).name + ')' : '') + ': ' + reason)
    }
    static Map<String, Object> read(String body, String product, String space) {
        if (body == null) { throw new IllegalArgumentException('Overview body could not be read.') }
        if (!space) { throw new IllegalArgumentException('Overview space is unknown.') }
        if (body.contains('cfcon-space-config-export/1') || body.contains('cfcon-project-config-export/1')) {
            throw new IllegalArgumentException('A detail export cannot be used as its own overview.')
        }
        List<Map<String, Object>> starts = matches(body, java.util.regex.Pattern.quote(prefix(product) + 'start'))
        List<Map<String, Object>> ends = matches(body, java.util.regex.Pattern.quote(prefix(product) + 'end'))
        if (starts.isEmpty() && ends.isEmpty() && !body.contains(prefix(product))) {
            return [before: body, after: '', columns: [], rows: []]
        }
        if (starts.size() != 1 || ends.size() != 1 || (starts.get(0).end as int) > (ends.get(0).start as int)) {
            throw new IllegalArgumentException('Overview table markers are missing, duplicated or out of order.')
        }
        String block = body.substring(starts.get(0).end as int, ends.get(0).start as int)
        def table = java.util.regex.Pattern.compile('(?s)^\\s*<table\\b[^>]*>\\s*<tbody\\b[^>]*>(.*?)</tbody>\\s*</table>\\s*$').matcher(block)
        if (!table.matches()) { throw new IllegalArgumentException('Overview table is malformed.') }
        String tableBody = table.group(1)
        if (tableBody.contains('<table')) { throw new IllegalArgumentException('Overview table is nested.') }
        List<List<String>> rows = []
        def rowMatcher = Cx.ROW.matcher(tableBody)
        int consumed = 0
        while (rowMatcher.find()) {
            if (!tableBody.substring(consumed, rowMatcher.start()).trim().isEmpty()) { throw new IllegalArgumentException('Unexpected overview table content.') }
            String row = rowMatcher.group(1)
            String where = rows.isEmpty() ? 'Overview header row' : 'Overview row ' + rows.size()
            if (row =~ /(?i)\b(?:rowspan|colspan)\s*=/) { throw new IllegalArgumentException(where + ' uses merged cells, which cannot be updated safely.') }
            List<String> cells = Cx.cellsOf(row)
            if (cells.isEmpty()) { throw new IllegalArgumentException(where + ' has no cells.') }
            rows.add(cells)
            consumed = rowMatcher.end()
        }
        if (!tableBody.substring(consumed).trim().isEmpty() || rows.isEmpty()) { throw new IllegalArgumentException('Overview header is missing.') }
        List<String> header = rows.remove(0)
        List<Map<String, String>> columns = []
        Set<String> keys = [] as Set
        for (int i = 1; i < header.size(); i++) {
            List<Map<String, Object>> marks = matches(header.get(i), java.util.regex.Pattern.quote(prefix(product) + 'col-') + '[A-Za-z0-9_-]+')
            if (marks.size() != 1) { throw new IllegalArgumentException('Overview column identity is missing or ambiguous.') }
            String name = (String) marks.get(0).name
            byte[] decoded = Base64.urlDecoder.decode(name.substring((prefix(product) + 'col-').length()))
            String key = new String(decoded, 'UTF-8')
            if (!keys.add(key)) { throw new IllegalArgumentException('Overview contains duplicate columns.') }
            columns.add([key: key, html: header.get(i)])
        }
        if (text(header.get(0)) != (product == 'jira' ? 'Project' : 'Space')) {
            throw new IllegalArgumentException('Overview header is not this exporter\'s header.')
        }
        Set<String> ids = [] as Set
        Set<String> titles = [] as Set
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i)
            if (row.size() != header.size()) { throw rowError(i + 1, row, product, 'the row has the wrong number of cells.') }
            Map<String, String> identity
            try { identity = rowIdentity(row, product, space) }
            catch (IllegalArgumentException error) { throw rowError(i + 1, row, product, error.getMessage()) }
            if (!ids.add(identity.id) || !titles.add(identity.space.toLowerCase(Locale.ROOT) + '\n' + identity.title.toLowerCase(Locale.ROOT))) {
                throw rowError(i + 1, row, product, 'the row repeats the export identity of an earlier row.')
            }
        }
        [before: body.substring(0, starts.get(0).start as int), after: body.substring(ends.get(0).end as int), columns: columns, rows: rows]
    }
    /* The export identities an overview already lists, so a list of projects or spaces can
     * mark what was exported before. Read only, through the same parse an update takes: a
     * table this exporter would refuse to update is refused here as well, never shown as
     * an overview without exports. */
    static List<Map<String, String>> exported(String body, String product, String space) {
        Map<String, Object> model = read(body, product, space)
        List<Map<String, String>> identities = []
        Iterator<List<String>> rowCursor = ((List<List<String>>) model.rows).iterator()
        while (rowCursor.hasNext()) {
            List<String> row = rowCursor.next()
            identities.add(rowIdentity(row, product, space))
        }
        identities
    }
    static String link(String title, String space, String label, String sectionAnchor) {
        '<ac:link' + (sectionAnchor ? ' ac:anchor="' + Cx.esc(sectionAnchor) + '"' : '') + '>' +
            '<ri:page ri:content-title="' + Cx.esc(title) + '" ri:space-key="' + Cx.esc(space) + '"/>' +
            '<ac:link-body>' + Cx.esc(label) + '</ac:link-body></ac:link>'
    }
    static String upsert(String body, String product, String pageId, String title, String space, String label, List<Map<String, String>> sections) {
        if (!(pageId ==~ /[0-9]+/) || !title || !space) { throw new IllegalArgumentException('Export page identity is incomplete.') }
        Map<String, Object> model = read(body, product, space)
        List<Map<String, String>> columns = (List<Map<String, String>>) model.columns
        List<List<String>> rows = (List<List<String>>) model.rows
        Map<String, Map<String, String>> byKey = [:]
        Iterator<Map<String, String>> sectionCursor = sections.iterator()
        while (sectionCursor.hasNext()) {
            Map<String, String> section = sectionCursor.next()
            if (byKey.put(section.key, section) != null) { throw new IllegalArgumentException('Export contains duplicate section identities.') }
            if (!columns.any { it.key == section.key }) {
                columns.add([key: section.key, html: anchor(prefix(product) + 'col-' + encode(section.key)) + Cx.esc(section.column)])
                rows.each { it.add('') }
            }
        }
        List<Integer> found = []
        for (int i = 0; i < rows.size(); i++) {
            Map<String, String> identity = rowIdentity(rows.get(i), product, space)
            if (identity.id == pageId || (identity.space.equalsIgnoreCase(space) && identity.title.equalsIgnoreCase(title))) { found.add(i) }
        }
        if (found.size() > 1) { throw new IllegalArgumentException('Export name and page ID match different overview rows.') }
        List<String> row = [anchor(prefix(product) + 'row-' + pageId) + link(title, space, label, null)]
        Iterator<Map<String, String>> columnsCursor = columns.iterator()
        while (columnsCursor.hasNext()) {
            Map<String, String> column = columnsCursor.next()
            Map<String, String> section = byKey.get(column.key)
            row.add(section == null ? '' : link(title, space, section.label + ' (' + section.count + ')', section.anchor))
        }
        if (found.isEmpty()) { rows.add(row) } else { rows.set(found.get(0), row) }
        StringBuilder out = new StringBuilder(model.before.toString())
        out.append(marker(product, 'start')).append('<table><tbody><tr><th>').append(product == 'jira' ? 'Project' : 'Space').append('</th>')
        columns.each { out.append('<th>').append(it.html).append('</th>') }
        out.append('</tr>')
        rows.each { cells ->
            out.append('<tr>')
            cells.each { out.append('<td>').append(it).append('</td>') }
            out.append('</tr>')
        }
        out.append('</tbody></table>').append(marker(product, 'end')).append(model.after).toString()
    }
    static boolean confirmed(String body, String product, String pageId, String title, String space, String label, List<Map<String, String>> sections) {
        Map<String, Object> model = read(body, product, space)
        List<Map<String, String>> columns = (List<Map<String, String>>) model.columns
        List<List<String>> rows = (List<List<String>>) model.rows
        List<String> row = rows.find { rowIdentity(it, product, space).id == pageId }
        if (row == null) { return false }
        Map<String, String> identity = rowIdentity(row, product, space)
        if (identity.title != title || identity.space != space || text(row.get(0)) != Cx.plainText(Cx.esc(label))) { return false }
        Iterator<Map<String, String>> sectionCursor = sections.iterator()
        while (sectionCursor.hasNext()) {
            Map<String, String> section = sectionCursor.next()
            int column = columns.findIndexOf { it.key == section.key }
            if (column < 0) { return false }
            String cell = row.get(column + 1)
            def resource = java.util.regex.Pattern.compile('<ri:page\\b[^>]*/>').matcher(cell)
            def target = java.util.regex.Pattern.compile('<ac:link\\b[^>]*>').matcher(cell)
            if (text(cell) != Cx.plainText(Cx.esc(section.label + ' (' + section.count + ')')) || !resource.find() || !target.find() ||
                attr(resource.group(), 'ri:content-title') != title || (attr(resource.group(), 'ri:space-key') ?: space) != space ||
                attr(target.group(), 'ac:anchor') != section.anchor) { return false }
        }
        true
    }
    /* A section anchor is written immediately before its Expand, and the Expand title is the overview cell text. */
    static final java.util.regex.Pattern SECTION_EXPAND = java.util.regex.Pattern.compile(
        '(?s)\\s*<ac:structured-macro\\b(?=[^>]*\\bac:name="expand")[^>]*>\\s*<ac:parameter\\b(?=[^>]*\\bac:name="title")[^>]*>(.*?)</ac:parameter>')
    /* The label and sections upsert received when this detail page was exported, read back off the page itself.
     * Anything that does not parse exactly refuses the page: a guessed row is worse than a missing one. */
    static Map<String, Object> detail(String body, String product) {
        String own = product == 'jira' ? 'cfcon-project-config-export/1' : 'cfcon-space-config-export/1'
        String foreign = product == 'jira' ? 'cfcon-space-config-export/1' : 'cfcon-project-config-export/1'
        String noun = product == 'jira' ? 'project' : 'space'
        if (body == null || !body.contains(own)) {
            throw new IllegalArgumentException(body != null && body.contains(foreign)
                ? 'The page is an export of the other product; rebuild it from that endpoint.'
                : 'The page does not carry the ' + product + ' export marker.')
        }
        def header = java.util.regex.Pattern.compile('(?s)<p>Complete configuration of ' + noun + ' <strong>(.*?)</strong> \\(').matcher(body)
        if (!header.find()) { throw new IllegalArgumentException('The page header names no ' + noun + '.') }
        /* The renderer writes "unknown" when the payload had no name; the row label then came from elsewhere. */
        String label = decode(header.group(1))
        if (label == 'unknown') { throw new IllegalArgumentException('The ' + noun + ' name is not on the page.') }
        List<Map<String, String>> sections = []
        Set<String> keys = [] as Set
        Iterator<Map<String, Object>> markCursor = matches(body, 'cfcon-config-section-[A-Za-z0-9_-]+').iterator()
        while (markCursor.hasNext()) {
            Map<String, Object> mark = markCursor.next()
            String name = (String) mark.name
            def heading = SECTION_EXPAND.matcher(body)
            heading.region(mark.end as int, body.length())
            if (!heading.lookingAt()) { throw new IllegalArgumentException('Section anchor ' + name + ' is not followed by its heading.') }
            /* The count never contains a parenthesis, so the label ends at the LAST " (", as in memberLabelOf. */
            String title = decode(heading.group(1))
            int cut = title.lastIndexOf(' (')
            if (cut < 0 || !title.endsWith(')')) { throw new IllegalArgumentException('Section heading "' + title + '" has no count.') }
            String key = new String(Base64.urlDecoder.decode(name.substring('cfcon-config-section-'.length())), 'UTF-8')
            if (!keys.add(key)) { throw new IllegalArgumentException('The page repeats section ' + key + '.') }
            sections.add(section([kind: key], sections.size(), title.substring(0, cut), title.substring(cut + 2, title.length() - 1)))
        }
        [label: label, sections: sections]
    }
    /* Adds a row only for a page the overview does not know yet. A row with the same page ID, or with the same
     * title and another page ID, is left exactly as it is: a rebuild restores what is missing, it never decides
     * between two pages. Entries are [id, title, label, sections]; results keep their order. */
    static Map<String, Object> rebuild(String body, String product, String space, List<Map<String, Object>> entries) {
        String merged = body
        List<Map<String, Object>> results = []
        int added = 0
        Iterator<Map<String, Object>> entriesCursor = entries.iterator()
        while (entriesCursor.hasNext()) {
            Map<String, Object> entry = entriesCursor.next()
            String id = (String) entry.get('id')
            String title = (String) entry.get('title')
            Map<String, Object> result = [pageId: id, title: title, result: 'skipped', reason: null]
            results.add(result)
            boolean present = false
            String claimed = null
            Iterator<List<String>> rowCursor = ((List<List<String>>) read(merged, product, space).rows).iterator()
            while (rowCursor.hasNext()) {
                List<String> row = rowCursor.next()
                Map<String, String> identity = rowIdentity(row, product, space)
                if (identity.id == id) { present = true }
                else if (identity.space.equalsIgnoreCase(space) && identity.title.equalsIgnoreCase(title)) { claimed = identity.id }
            }
            if (present) {
                result.put('result', 'present')
                result.put('reason', 'The overview already has a row for this page; it is left as it is.')
            } else if (claimed != null) {
                result.put('reason', 'A row with this title already points to page ' + claimed + '.')
            } else {
                try {
                    merged = upsert(merged, product, id, title, space, (String) entry.get('label'), (List<Map<String, String>>) entry.get('sections'))
                    result.put('result', 'added')
                    added++
                } catch (IllegalArgumentException error) { result.put('reason', error.getMessage()) }
            }
        }
        [body: merged, results: results, added: added]
    }
}
