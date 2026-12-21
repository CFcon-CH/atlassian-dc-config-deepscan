/* Shared contract exercised against each endpoint's actual embedded classes. */
Class overviewClass = null
try { overviewClass = getClass().classLoader.loadClass('ConfigOverview') } catch (ClassNotFoundException ignored) { }
assert overviewClass != null : 'OP-1475: the persistent overview implementation is missing'
Class coordinatorClass = getClass().classLoader.loadClass('OverviewExport')
int checks = 0
def verify = { boolean condition, String description ->
    assert condition : description
    checks++
}
String product = binding.getVariable('product')
def renderDetail = binding.getVariable('renderDetail')
def payload = { String name ->
    [project: [key: name, name: name], space: [key: name, name: name],
     sections: [[kind: 'details', label: 'Details', children: [
         [kind: 'field', label: 'Status', value: 'Current', children: []]]],
         [kind: 'permissions', label: 'Permissions', children: [
         [kind: 'grant', label: 'View', children: []]]]]]
}
def firstDetail = renderDetail(payload('Alpha'))
verify(firstDetail.sections.size() == 2, 'capture each exported section')
firstDetail.sections.each { section ->
    verify(firstDetail.storage.contains(overviewClass.anchor(section.anchor)), 'detail carries its section anchor')
    verify(firstDetail.storage.indexOf(overviewClass.anchor(section.anchor)) <
        firstDetail.storage.indexOf('<ac:parameter ac:name="title">' + section.label),
        'anchor precedes the existing Expand, outside its collapsed body')
}
String original = '<p>KEEP introduction &amp; notes</p><table><tbody><tr><td>KEEP other table</td></tr></tbody></table>'
String a = overviewClass.upsert(original, product, '101', 'Export Alpha', 'DOC', 'Alpha', firstDetail.sections)
verify(a.startsWith(original), 'preserve all unmarked parent content')
verify(a.contains('ac:anchor="' + firstDetail.sections[0].anchor + '"'), 'section uses native anchor link')
verify(a.contains('ri:content-title="Export Alpha" ri:space-key="DOC"'), 'section targets the exported page')
verify(a.contains(firstDetail.sections[0].count), 'use the detail renderer count')
String b = overviewClass.upsert(a, product, '102', 'Export Beta', 'DOC', 'Beta', firstDetail.sections)
verify(overviewClass.read(b, product, 'DOC').rows.size() == 2, 'second exported page appends one row')
verify(overviewClass.exported(b, product, 'DOC').collect { it.id + ' ' + it.title + ' ' + it.space } ==
    ['101 Export Alpha DOC', '102 Export Beta DOC'], 'the overview lists the identity of every export it holds')
verify(overviewClass.exported(original, product, 'DOC').isEmpty(), 'a parent without an overview table lists no export')
verify(overviewClass.exported(b, product == 'jira' ? 'confluence' : 'jira', 'DOC').isEmpty(),
    'the other product\'s overview is not this product\'s exports')
boolean brokenRefused = false
try { overviewClass.exported(b.replace('</tbody>', ''), product, 'DOC') } catch (IllegalArgumentException expected) { brokenRefused = true }
verify(brokenRefused, 'a table this exporter would refuse to update is refused, not read as no exports')
String repeat = overviewClass.upsert(b, product, '101', 'Export Alpha', 'DOC', 'Alpha updated', firstDetail.sections)
verify(overviewClass.read(repeat, product, 'DOC').rows.size() == 2, 'same export name updates its row')
verify(repeat.contains('Alpha updated'), 'updated row contains current label')
verify(overviewClass.read(repeat, product, 'DOC').rows[1] == overviewClass.read(b, product, 'DOC').rows[1], 'keep other row verbatim')
String replaced = overviewClass.upsert(repeat, product, '999', 'Export Alpha', 'DOC', 'Replacement', firstDetail.sections)
verify(overviewClass.read(replaced, product, 'DOC').rows.size() == 2, 'same name with a new page ID updates its row')
verify(overviewClass.rowIdentity(overviewClass.read(replaced, product, 'DOC').rows[0], product, 'DOC').id == '999', 'replacement updates links and identity')
String renamed = overviewClass.upsert(replaced, product, '999', 'Renamed export', 'DOC', 'Renamed', firstDetail.sections)
verify(overviewClass.read(renamed, product, 'DOC').rows.size() == 2, 'page ID also deduplicates a renamed export')
def extraSections = firstDetail.sections + [[key: 'extra', column: 'Extra', label: 'Extra', anchor: 'section-extra', count: '3 items']]
String grown = overviewClass.upsert(renamed, product, '103', 'Export Gamma', 'DOC', 'Gamma', extraSections)
verify(overviewClass.read(grown, product, 'DOC').columns.size() == 3, 'new sections extend the header')
verify(overviewClass.read(grown, product, 'DOC').rows.every { it.size() == 4 }, 'older rows receive an empty new column')
String edited = grown.replace('<ac:structured-macro ', '<ac:structured-macro ac:macro-id="editor-id" ')
verify(overviewClass.read(edited, product, 'DOC').rows.size() == 3, 'editor macro IDs retain identity')
String coexisting = overviewClass.upsert(edited, product == 'jira' ? 'confluence' : 'jira', '201', 'Other product', 'DOC', 'Other', firstDetail.sections)
verify(overviewClass.read(coexisting, product, 'DOC').rows.size() == 3, 'product overviews coexist without losing rows')
String hostile = overviewClass.upsert('', product, '104', 'Quotes " & <title>', 'DOC', '<script>bad</script>', firstDetail.sections)
verify(!hostile.contains('<script>'), 'escape row display names')
verify(hostile.contains('&quot;') && hostile.contains('&lt;title&gt;'), 'escape resource attributes')
verify(overviewClass.confirmed(hostile, product, '104', 'Quotes " & <title>', 'DOC', '<script>bad</script>', firstDetail.sections), 'escaped names and titles confirm after readback')
String numericEntities = hostile.replace('&quot;', '&#34;').replace('&lt;', '&#x3C;').replace('&gt;', '&#62;').replace('&amp;', '&#38;')
numericEntities = overviewClass.upsert(numericEntities, product, '904', 'Quotes " & <title>', 'DOC', 'Replacement', firstDetail.sections)
verify(overviewClass.read(numericEntities, product, 'DOC').rows.size() == 1, 'editor entity normalization still matches the export name')
String spaced = overviewClass.upsert('', product, '901', 'Export  Alpha', 'DOC', 'Alpha', firstDetail.sections)
spaced = overviewClass.upsert(spaced, product, '902', 'Export  Alpha', 'DOC', 'Replacement', firstDetail.sections)
verify(overviewClass.read(spaced, product, 'DOC').rows.size() == 1, 'export name comparison preserves significant whitespace')
def refuses = { String body ->
    boolean refused = false
    try { overviewClass.upsert(body, product, '105', 'New', 'DOC', 'New', firstDetail.sections) }
    catch (IllegalArgumentException ignored) { refused = true }
    verify(refused, 'refuse malformed or ambiguous owned content')
}
refuses(a.replace(overviewClass.marker(product, 'end'), ''))
refuses(a + overviewClass.marker(product, 'start'))
refuses(a.replace('<th>', '<th colspan="2">'))
refuses(a.replace('cfcon-overview-' + product + '-row-101', 'missing-row'))
refuses(firstDetail.storage)
refuses(a.replace('ri:space-key="DOC"/>', 'ri:space-key="DOC"/><ri:page ri:content-title="Another" ri:space-key="DOC"/>'))
String duplicate = a.replace('</tbody>', '<tr>' + overviewClass.read(a, product, 'DOC').rows[0].collect { '<td>' + it + '</td>' }.join('') + '</tr></tbody>')
refuses(duplicate)
boolean collision = false
try { overviewClass.upsert(b, product, '101', 'Export Beta', 'DOC', 'Collision', firstDetail.sections) }
catch (IllegalArgumentException ignored) { collision = true }
verify(collision, 'conflicting title and ID matches refuse instead of choosing a row')
/* Storage format makes ri:space-key optional: a link without it points into the overview page's own space. */
String relative = b.replace('<ri:page ri:content-title="Export Alpha" ri:space-key="DOC"/>', '<ri:page ri:content-title="Export Alpha"/>')
verify(relative != b && overviewClass.read(relative, product, 'DOC').rows.size() == 2, 'a relative page link is a readable row')
verify(overviewClass.rowIdentity(overviewClass.read(relative, product, 'DOC').rows[0], product, 'DOC').space == 'DOC', 'a relative link reads as the overview space')
String relativeGrown = overviewClass.upsert(relative, product, '103', 'Export Gamma', 'DOC', 'Gamma', firstDetail.sections)
verify(overviewClass.read(relativeGrown, product, 'DOC').rows.size() == 3, 'a relative row does not block a new export row')
verify(overviewClass.read(relativeGrown, product, 'DOC').rows[0] == overviewClass.read(relative, product, 'DOC').rows[0], 'a relative row is kept verbatim')
String relativeRenewed = overviewClass.upsert(relative, product, '777', 'Export Alpha', 'DOC', 'Again', firstDetail.sections)
verify(overviewClass.read(relativeRenewed, product, 'DOC').rows.size() == 2, 'a relative row still matches its export name')
verify(overviewClass.rowIdentity(overviewClass.read(relativeRenewed, product, 'DOC').rows[0], product, 'DOC').id == '777', 'the matched relative row takes the new page ID')
String stripped = a.replace(' ri:space-key="DOC"', '')
verify(overviewClass.confirmed(stripped, product, '101', 'Export Alpha', 'DOC', 'Alpha', firstDetail.sections), 'relative links confirm after readback')
String otherSpace = a.replace('ri:space-key="DOC"', 'ri:space-key="OTHER"')
verify(!overviewClass.confirmed(otherSpace, product, '101', 'Export Alpha', 'DOC', 'Alpha', firstDetail.sections), 'a link into another space is not relative')
verify(overviewClass.read(overviewClass.upsert(otherSpace, product, '105', 'Export Alpha', 'DOC', 'New', firstDetail.sections), product, 'DOC').rows.size() == 2,
    'a same-title row in another space is a different export')
refuses(a.replace('ri:content-title="Export Alpha" ', ''))
def readError = { String body, String space ->
    try { overviewClass.read(body, product, space); null }
    catch (IllegalArgumentException error) { error.message }
}
verify(readError(b.replace('ri:content-title="Export Beta" ', ''), 'DOC') ==
    'Overview row 2 (cfcon-overview-' + product + '-row-102): the page link has no ri:content-title.', 'a row error names position and anchor')
verify(readError(a.replace('cfcon-overview-' + product + '-row-101', 'missing-row'), 'DOC')?.startsWith('Overview row 1: '), 'a row without an anchor is named by position')
String duplicateError = readError(duplicate, 'DOC')
verify(duplicateError?.startsWith('Overview row 2 (') && duplicateError.endsWith('repeats the export identity of an earlier row.'), 'a duplicate names the later row')
verify(readError(a, null) != null && readError(a, '') != null, 'an unknown overview space fails closed')

Map target = [ok: true, id: '10', title: 'Overview', spaceKey: 'DOC', version: 1, storage: original]
int writes = 0
def readTarget = { -> new LinkedHashMap(target) }
def saveTarget = { Map page, String storage ->
    assert page.version == target.version : 'optimistic version used'
    writes++
    target.storage = storage
    target.version++
    [ok: true]
}
def maintain = { String id, String title, Closure reader, Closure writer ->
    coordinatorClass.maintain(product, '10', id, title, 'DOC', 'Label', firstDetail.sections, reader, writer)
}
verify(maintain('101', 'Export Alpha', readTarget, saveTarget).state == 'updated', 'save and independently verify the overview row')
verify(maintain('102', 'Export Beta', readTarget, saveTarget).state == 'updated', 'second transport update verified')
verify(maintain('999', 'Export Alpha', readTarget, saveTarget).state == 'updated', 'same-title replacement verified')
verify(overviewClass.read(target.storage, product, 'DOC').rows.size() == 2, 'transport sequence has only two rows')
verify(maintain('103', 'Export Gamma', { [ok: false, error: 'read denied'] }, saveTarget).state == 'failed', 'failed read never becomes empty content')
verify(writes == 3, 'failed read performs no write')
verify(maintain('103', 'Export Gamma', { [ok: true, id: '11', spaceKey: 'DOC', title: 'Wrong', version: 1, storage: ''] }, saveTarget).state == 'failed', 'wrong target identity performs no write')
verify(maintain('103', 'Export Gamma', readTarget, { page, storage -> [ok: false, refused: true, error: '409 conflict'] }).state == 'failed', 'confirmed refusal preserves existing overview')
verify(maintain('103', 'Export Gamma', readTarget, { page, storage -> [ok: false, error: 'read timeout'] }).state == 'unknown', 'unconfirmed write error does not claim no save')
verify(maintain('103', 'Export Gamma', readTarget, { page, storage -> saveTarget(page, storage); throw new IOException('read timeout') }).state == 'updated', 'readback confirms a save despite a transport exception')
verify(coordinatorClass.maintain(product, '10', '104', 'Whitespace', 'DOC', 'Two  spaces', firstDetail.sections, readTarget, saveTarget).state == 'updated', 'display whitespace does not invalidate a saved row')
int reads = 0
verify(maintain('103', 'Export Gamma', { ++reads == 1 ? readTarget() : [ok: false, error: 'readback unavailable'] }, { page, storage -> [ok: true] }).state == 'unknown', 'failed readback is UNKNOWN')
verify(maintain('103', 'Export Gamma', readTarget, { page, storage -> [ok: true] }).state == 'unknown', 'accepted save without target effect is unconfirmed')
verify(coordinatorClass.maintain(product, null, '1', 'Title', 'DOC', 'Label', [], { assert false }, { assert false }).state == 'skipped', 'no selected parent preserves original export behavior')
target.storage = target.storage.replace(' ri:space-key="DOC"', '')
verify(maintain('105', 'Export Delta', readTarget, saveTarget).state == 'updated', 'an editor-normalised overview still accepts a new row')
def strippingReader = { -> Map page = readTarget(); page.storage = page.storage.replace(' ri:space-key="DOC"', ''); page }
verify(maintain('106', 'Export Epsilon', strippingReader, saveTarget).state == 'updated', 'a readback without space keys still confirms the row')

/* OP-1488: a missing row is rebuilt from the detail page alone, and only exactly. */
Map parsedDetail = overviewClass.detail(firstDetail.storage, product)
verify(parsedDetail.sections == firstDetail.sections, 'detail parse reproduces the exported sections byte for byte')
verify(parsedDetail.label == 'Alpha', 'detail parse reads the name the row label was taken from')
def entry = { String id, String title, Map parsed -> [id: id, title: title, label: parsed.label, sections: parsed.sections] }
Map rebuilt = overviewClass.rebuild(original, product, 'DOC', [entry('101', 'Export Alpha', parsedDetail)])
verify(rebuilt.body == a && rebuilt.added == 1 && rebuilt.results[0].result == 'added', 'a rebuilt row equals the row the export wrote')
Map kept = overviewClass.rebuild(a, product, 'DOC', [entry('101', 'Export Alpha', [label: 'Changed', sections: []]),
    entry('555', 'export alpha', parsedDetail), entry('102', 'Export Beta', parsedDetail)])
verify(kept.results*.result == ['present', 'skipped', 'added'] && kept.added == 1, 'present rows stay, a same-title row with another page ID is not replaced')
verify(kept.results[1].reason.contains('101'), 'the skipped page names the row that holds its title')
verify(overviewClass.read(kept.body, product, 'DOC').rows[0] == overviewClass.read(a, product, 'DOC').rows[0], 'a present row is kept verbatim')
def detailError = { String body ->
    try { overviewClass.detail(body, product); null }
    catch (IllegalArgumentException error) { error.message }
}
String ownMarker = product == 'jira' ? 'cfcon-project-config-export/1' : 'cfcon-space-config-export/1'
String otherMarker = product == 'jira' ? 'cfcon-space-config-export/1' : 'cfcon-project-config-export/1'
String firstAnchor = overviewClass.anchor(firstDetail.sections[0].anchor)
String expandStart = '<ac:structured-macro ac:name="expand">'
verify(detailError(firstDetail.storage.replace(ownMarker, 'no-marker'))?.contains('export marker'), 'a page without the marker is refused')
verify(detailError(firstDetail.storage.replace(ownMarker, otherMarker))?.contains('other product'), 'an export of the other product is refused')
verify(detailError(firstDetail.storage.replace(firstAnchor + expandStart, firstAnchor + '<p>moved</p>' + expandStart))?.contains('not followed'),
    'an anchor without its heading refuses the page')
verify(detailError(firstDetail.storage.replace(firstAnchor, firstAnchor + expandStart + '<ac:parameter ac:name="title">Copy (1 item)</ac:parameter>' +
    '<ac:rich-text-body></ac:rich-text-body></ac:structured-macro>' + firstAnchor))?.contains('repeats section'), 'a repeated section refuses the page')
verify(detailError(firstDetail.storage.replace('<ac:parameter ac:name="title">' + firstDetail.sections[0].label + ' (',
    '<ac:parameter ac:name="title">' + firstDetail.sections[0].label + ' ['))?.contains('has no count'), 'a heading without its count refuses the page')
verify(detailError(firstDetail.storage.replace('<p>Complete configuration of', '<p>Configuration of'))?.contains('names no'), 'a page without its header is refused')
Map nameless = payload('Gamma')
nameless.space = [key: 'Gamma']
nameless.project = [key: 'Gamma']
verify(detailError(renderDetail(nameless).storage)?.contains('name is not on the page'), 'an unknown name is skipped, never guessed')
Map odd = payload('R&D (EMEA) "x"')
odd.sections[1].label = 'Grants (legacy)'
def oddDetail = renderDetail(odd)
Map oddParsed = overviewClass.detail(oddDetail.storage, product)
verify(oddParsed.sections == oddDetail.sections && oddParsed.label == 'R&D (EMEA) "x"', 'parentheses and entities round-trip')
Map reEncoded = overviewClass.detail(oddDetail.storage.replace('&amp;', '&#38;').replace('&quot;', '&#x22;'), product)
verify(reEncoded == oddParsed, 'editor entity normalisation does not change the parse')

Map hub = [ok: true, id: '20', title: 'Hub', spaceKey: 'DOC', version: 3, storage: original]
int hubWrites = 0
def readHub = { -> new LinkedHashMap(hub) }
def saveHub = { Map page, String storage ->
    assert page.version == hub.version : 'optimistic version used'
    hubWrites++
    hub.storage = storage
    hub.version++
    [ok: true]
}
List twoEntries = [entry('301', 'Export Alpha', parsedDetail), entry('302', 'Export Beta', parsedDetail)]
Map built = coordinatorClass.rebuild(product, '20', 'DOC', twoEntries, readHub, saveHub)
verify(built.state == 'updated' && hubWrites == 1 && built.pageVersion == 4, 'one save adds every missing row')
verify(built.results*.result == ['added', 'added'] && overviewClass.read(hub.storage, product, 'DOC').rows.size() == 2, 'each added row is confirmed')
Map repeated = coordinatorClass.rebuild(product, '20', 'DOC', twoEntries, readHub, saveHub)
verify(repeated.state == 'unchanged' && hubWrites == 1 && repeated.results*.result == ['present', 'present'], 'nothing missing performs no write')
List mixedEntries = [twoEntries[0], entry('303', 'Export Gamma', parsedDetail)]
Map mixedPage = new LinkedHashMap(hub)
int mixedWrites = 0
Map mixedRebuild = coordinatorClass.rebuild(product, '20', 'DOC', mixedEntries,
    { -> new LinkedHashMap(mixedPage) }, { Map readPage, String storage ->
        assert readPage.version == mixedPage.version
        mixedPage.storage = storage
        mixedPage.version++
        mixedWrites++
        [ok: true]
    })
verify(mixedRebuild.state == 'updated' && mixedWrites == 1 && mixedRebuild.results*.result == ['present', 'added'],
    'a rebuild with an existing row and a missing row confirms only the new row')
verify(overviewClass.read(mixedPage.storage, product, 'DOC').rows.take(2) == overviewClass.read(hub.storage, product, 'DOC').rows,
    'both existing rows are unchanged after the mixed rebuild')
String hubBefore = hub.storage
Map refusedRebuild = coordinatorClass.rebuild(product, '20', 'DOC', [entry('303', 'Export Gamma', parsedDetail)], readHub,
    { page, storage -> [ok: false, refused: true, error: '409 conflict'] })
verify(refusedRebuild.state == 'failed' && refusedRebuild.results[0].result == 'skipped' && hub.storage == hubBefore, 'a refused write adds nothing')
Map staleRebuild = coordinatorClass.rebuild(product, '20', 'DOC', [entry('303', 'Export Gamma', parsedDetail)], readHub, { page, storage -> [ok: true] })
verify(staleRebuild.state == 'unknown' && staleRebuild.results[0].result == 'unconfirmed', 'a readback without a new version is UNKNOWN')
Map silentRebuild = coordinatorClass.rebuild(product, '20', 'DOC', [entry('305', 'Export Zeta', parsedDetail)], readHub,
    { page, storage -> hub.storage = storage; [ok: true] })
verify(silentRebuild.state == 'unknown' && silentRebuild.results[0].result == 'unconfirmed', 'a row that appears without a new page version is UNKNOWN')
hub.storage = hubBefore
int hubReads = 0
Map lostRebuild = coordinatorClass.rebuild(product, '20', 'DOC', [entry('303', 'Export Gamma', parsedDetail)],
    { -> if (++hubReads > 1) { throw new IOException('readback gone') }; readHub() }, saveHub)
verify(lostRebuild.state == 'unknown' && lostRebuild.results[0].result == 'unconfirmed', 'a failed readback leaves the row unconfirmed')
int writesBefore = hubWrites
Map unreadRebuild = coordinatorClass.rebuild(product, '20', 'DOC', twoEntries, { [ok: false, error: 'read denied'] }, saveHub)
verify(unreadRebuild.state == 'failed' && unreadRebuild.results*.result == ['skipped', 'skipped'] && hubWrites == writesBefore,
    'a failed overview read is never an empty overview')
verify(coordinatorClass.rebuild(product, '20', 'DOC', twoEntries, { [ok: true, id: '21', spaceKey: 'DOC', title: 'Hub', version: 1, storage: ''] },
    saveHub).state == 'failed' && hubWrites == writesBefore, 'another page is never rebuilt into')
hub.storage = hub.storage + overviewClass.marker(product, 'start')
verify(coordinatorClass.rebuild(product, '20', 'DOC', [entry('304', 'Export Delta', parsedDetail)], readHub, saveHub).state == 'failed' &&
    hubWrites == writesBefore, 'a malformed overview is refused without a write')
verify(coordinatorClass.counts([[result: 'added'], [result: 'unread'], [result: 'skipped'], [result: 'added']]) ==
    [added: 2, present: 0, skipped: 1, unread: 1, unconfirmed: 0], 'every result value is counted')

String start = overviewClass.marker(product, 'start')
String end = overviewClass.marker(product, 'end')
String ownedTable = start + '<table><tbody>'
String closeTable = '</tbody></table>' + end
String columnAnchor = overviewClass.anchor(overviewClass.prefix(product) + 'col-' + overviewClass.encode(firstDetail.sections[0].key))
String rowAnchor = overviewClass.anchor(overviewClass.prefix(product) + 'row-101')
Map damagedOverview = [
    'Overview body could not be read.': null,
    'Overview table is nested.': a.replace('</td>', '<table><tbody></tbody></table></td>'),
    'Unexpected overview table content.': a.replace('<tbody>', '<tbody><p>Loose content</p>'),
    'Overview header row has no cells.': ownedTable + '<tr></tr>' + closeTable,
    'Overview header is missing.': ownedTable + closeTable,
    'Overview column identity is missing or ambiguous.': a.replace(columnAnchor, ''),
    'Overview contains duplicate columns.': a.replace('</th></tr>', '</th><th>' + columnAnchor + 'Copy</th></tr>'),
    'Overview table markers are missing, duplicated or out of order.': end + a.substring(0, a.length() - end.length())
]
damagedOverview.each { String diagnostic, String body ->
    verify(readError(body, 'DOC') == diagnostic, 'refuse damaged managed table: ' + diagnostic)
}
verify(readError(original + rowAnchor, 'DOC')?.contains('markers'), 'a lone owned row anchor is not an empty overview')
String shortRow = overviewClass.read(a, product, 'DOC').rows[0].dropRight(1).collect { '<td>' + it + '</td>' }.join('')
String originalRow = overviewClass.read(a, product, 'DOC').rows[0].collect { '<td>' + it + '</td>' }.join('')
verify(readError(a.replace(originalRow, shortRow), 'DOC')?.endsWith('the row has the wrong number of cells.'), 'a shortened row is not rewritten')
verify(readError(a.replaceFirst(/<ri:page\b[^>]*\/>/, ''), 'DOC')?.endsWith('the row anchor or page link is missing or ambiguous.'),
    'an owned row whose native page target was removed is refused')
verify(readError(b.replace('Export Beta', 'export alpha'), 'DOC')?.endsWith('the row repeats the export identity of an earlier row.'),
    'distinct page IDs do not make duplicate space/title rows safe')

def updateError = { String id, String title, String space, List sections ->
    try { overviewClass.upsert(a, product, id, title, space, 'Label', sections); null }
    catch (IllegalArgumentException error) { error.message }
}
[['page-draft', 'Export', 'DOC'], ['105', '', 'DOC'], ['105', 'Export', '']].each { identity ->
    verify(updateError(identity[0], identity[1], identity[2], []) == 'Export page identity is incomplete.', 'incomplete export identity is refused: ' + identity)
}
verify(updateError('105', 'Export', 'DOC', [firstDetail.sections[0], firstDetail.sections[0]]) == 'Export contains duplicate section identities.',
    'two sections cannot claim the same generated column')
String subset = overviewClass.upsert(a, product, '105', 'Other report', 'DOC', 'Other', [firstDetail.sections[0]])
verify(overviewClass.read(subset, product, 'DOC').rows[1].last() == '', 'existing columns without a matching section remain blank for the new row')

def rowConfirms = { String body, List sections -> overviewClass.confirmed(body, product, '101', 'Export Alpha', 'DOC', 'Alpha', sections) }
def section = firstDetail.sections[0]
String sectionLink = overviewClass.link('Export Alpha', 'DOC', section.label + ' (' + section.count + ')', section.anchor)
verify(a.contains(sectionLink) && rowConfirms(a, firstDetail.sections), 'control: the canonical section link confirms')
Map editedTargets = [
    caption: sectionLink.replace(section.label, 'Old section'),
    resource: sectionLink.replaceFirst(/<ri:page\b[^>]*\/>/, ''),
    macro: sectionLink.replaceFirst(/<ac:link\b[^>]*>/, '').replace('</ac:link>', ''),
    title: sectionLink.replace('Export Alpha', 'Renamed detail'),
    space: sectionLink.replace('ri:space-key="DOC"', 'ri:space-key="OTHER"'),
    anchor: sectionLink.replace(section.anchor, 'old-section')
]
editedTargets.each { String part, String rewritten ->
    verify(rewritten != sectionLink && !rowConfirms(a.replace(sectionLink, rewritten), firstDetail.sections),
        'readback does not confirm a section with changed ' + part)
}
verify(!rowConfirms(a, extraSections), 'a missing section column cannot confirm a write')
verify(!rowConfirms(a.replace('>Alpha</ac:link-body>', '>Old label</ac:link-body>'), firstDetail.sections), 'a stale row caption is not confirmed')
verify(!rowConfirms(a.replace('ri:content-title="Export Alpha"', 'ri:content-title="Renamed detail"'), firstDetail.sections), 'a stale page title is not confirmed')
verify(detailError(null)?.contains('export marker'), 'a missing detail body is not rebuilt')
verify(detailError(firstDetail.storage.replace(section.count + ')</ac:parameter>', section.count + '</ac:parameter>'))?.contains('has no count'),
    'a detail heading with an unclosed count cannot be rebuilt')

// A page response may be found yet omit an expansion, or another version may be
// returned after a concurrent edit. Exercise the coordinator's read/write boundary.
Map parentPage = [ok: true, id: '10', title: 'Overview', spaceKey: 'DOC', version: 7, storage: original]
List newEntry = [entry('101', 'Export Alpha', parsedDetail)]
def mustNotSave = { page, storage -> assert false : 'unconfirmed parent must not be written' }
def rebuildBoundary = { List entries, Closure reader, Closure writer -> coordinatorClass.rebuild(product, '10', 'DOC', entries, reader, writer) }
[[spaceKey: 'OTHER'], [title: null], [version: null], [version: 0], [storage: null]].each { Map patch ->
    Closure incomplete = { parentPage + patch }
    verify(maintain('101', 'Export Alpha', incomplete, mustNotSave).reason.startsWith('Overview identity, body or version'),
        'maintenance refuses incomplete parent metadata: ' + patch.keySet())
    Map result = rebuildBoundary(newEntry, incomplete, mustNotSave)
    verify(result.state == 'failed' && result.results*.result == ['skipped'], 'rebuild keeps the child skipped: ' + patch.keySet())
}
verify(maintain('10', 'Overview', { parentPage }, mustNotSave).state == 'failed', 'an overview cannot serve as its own detail page')

[[id: '11'], [spaceKey: 'OTHER'], [version: null], [storage: original]].each { Map patch ->
    int requests = 0
    String putBody = null
    Map result = maintain('101', 'Export Alpha', {
        if (++requests == 1) return parentPage
        parentPage + [version: 8, storage: putBody] + patch
    }, { Map snapshot, String storage ->
        assert snapshot.version == 7
        putBody = storage
        [ok: true]
    })
    verify(requests == 2 && result.state == 'unknown' && result.reason.contains('could not be confirmed'), 'maintenance declines mismatched readback: ' + patch.keySet())
}
int verifyReads = 0
Map gone = maintain('101', 'Export Alpha', {
    if (++verifyReads == 1) return parentPage
    throw new IOException('page unavailable after save')
}, { page, storage -> [ok: true] })
verify(gone == [state: 'unknown', reason: 'Overview verify: IOException: page unavailable after save'], 'readback transport failure remains unknown')

[[ok: false, error: 'read denied'], [id: '11'], [spaceKey: 'OTHER'], [version: null]].each { Map patch ->
    int requests = 0
    String submitted = null
    Map result = rebuildBoundary(newEntry, {
        if (++requests == 1) return parentPage
        parentPage + [version: 8, storage: submitted] + patch
    }, { Map snapshot, String storage ->
        assert snapshot.version == 7
        submitted = storage
        [ok: true]
    })
    verify(requests == 2 && result.state == 'unknown' && result.results*.result == ['unconfirmed'], 'rebuild cannot claim a child after mismatched readback: ' + patch.keySet())
}
Closure conflict = { page, storage -> [ok: false, refused: true] }
verify(maintain('101', 'Export Alpha', { parentPage }, conflict).reason == 'Overview write was refused: write refused', 'maintenance reports a refusal without a remote detail')
Map conflictResult = rebuildBoundary(newEntry, { parentPage }, conflict)
verify(conflictResult.reason == 'Overview write was refused: write refused' && conflictResult.results*.result == ['skipped'], 'rebuild reports a refusal without a remote detail')

File repo = new File(System.getProperty('repoRoot', '.'))
/*
 * Confluence application link transport
 * The source-derived transport contract uses a fake authenticated factory.
 * Every request is captured in memory.
 */
if (product == 'jira') {
    String source = new File(repo, 'dist/jira/jiraDCprojectConfig.groovy').getText('UTF-8')
    String transport = source.substring(source.indexOf('Map<String, Object> confluenceOverviewRead('),
        source.indexOf('Map<String, Object> confluenceParentPage('))
    List calls = []
    Map remote = [id: '10', type: 'page', title: 'Overview', space: [key: 'DOC'],
        version: [number: 7], body: [storage: [value: '<p>Existing notes</p>']]]
    Closure call = { factory, method, path, body -> calls.add([method: method.toString(), path: path, body: body]); [ok: true, json: remote] }
    def harness = new GroovyShell(getClass().classLoader, new Binding([confluenceCall: call])).evaluate(
        'import groovy.json.JsonOutput\nclass ApplicationLinkRequestFactory {}\nclass Request { enum MethodType { GET, PUT } }\n' + transport + '\nreturn this')
    def factory = harness.class.classLoader.loadClass('ApplicationLinkRequestFactory').getDeclaredConstructor().newInstance()
    Map readPage = harness.confluenceOverviewRead(factory, '10')
    verify(readPage.storage == '<p>Existing notes</p>' && readPage.version == 7, 'Jira transport reads actual storage/version')
    verify(calls[0].path == '/rest/api/content/10?expand=body.storage,version,space', 'read all required target evidence in one call')
    harness.confluenceOverviewWrite(factory, readPage, 'merged')
    Map update = new groovy.json.JsonSlurper().parseText(calls[1].body)
    verify(update.version.number == 8 && update.body.storage.value == 'merged', 'Jira transport increments the measured version')
    verify(!update.containsKey('ancestors') && update.title == 'Overview', 'overview update leaves page position and title intact')
    remote.body = [:]
    verify(harness.confluenceOverviewRead(factory, '10').ok == false, 'missing remote storage is a failed read')
    /* OP-1488: the child listing of the overview page, routed by path. */
    List childCalls = []
    Closure respond = { String path -> [ok: false, error: 'unexpected ' + path] }
    def childHarness = new GroovyShell(getClass().classLoader, new Binding([confluenceCall: { f, method, path, body ->
        childCalls.add(path); respond(path) }])).evaluate(
        'import groovy.json.JsonOutput\nclass ApplicationLinkRequestFactory {}\nclass Request { enum MethodType { GET, PUT } }\n' + transport + '\nreturn this')
    def childFactory = childHarness.class.classLoader.loadClass('ApplicationLinkRequestFactory').getDeclaredConstructor().newInstance()
    respond = { String path ->
        path.endsWith('start=0') ? [ok: true, json: [results: [[id: '21', title: 'A'], [id: '22', title: 'B']], _links: [next: '/more']]]
            : [ok: true, json: [results: [[id: '23', title: 'C'], [id: '21', title: 'A'], [title: 'No id']], _links: [:]]]
    }
    Map listed = childHarness.confluenceChildPages(childFactory, '10')
    verify(childCalls == ['/rest/api/content/10/child/page?limit=25&start=0', '/rest/api/content/10/child/page?limit=25&start=2'],
        'the child listing follows the next link and advances by the rows that came back')
    verify(listed.ok == true && listed.truncated == false && listed.children*.id == ['21', '22', '23', ''], 'children are deduplicated and an entry without ID stays visible')
    int served = 0
    respond = { String path -> [ok: true, json: [results: [[id: String.valueOf(100 + served++), title: 'X']], _links: [next: '/more']]] }
    int cap = getClass().classLoader.loadClass('Cx').MAX_CHILD_PAGES
    Map capped = childHarness.confluenceChildPages(childFactory, '10')
    verify(capped.ok == true && capped.truncated == true && capped.children.size() == cap, 'a listing past the cap is truncated, not complete')
    respond = { String path -> [ok: true, json: [size: 0]] }
    verify(childHarness.confluenceChildPages(childFactory, '10').ok == false, 'a listing without a results list is a failed read')
    respond = { String path -> [ok: true, json: [results: ['not a page'], _links: [:]]] }
    verify(childHarness.confluenceChildPages(childFactory, '10').ok == false, 'a listing entry that is not a page fails the read')
    respond = { String path -> [ok: false, error: 'HTTP 403'] }
    Map denied = childHarness.confluenceChildPages(childFactory, '10')
    verify(denied.ok == false && denied.children.isEmpty() && denied.error == 'HTTP 403', 'a refused listing is never a page without children')
    respond = { String path -> [ok: true, json: [id: '21', type: 'page', title: 'Export Alpha', space: [key: 'DOC'], version: [number: 2],
        body: [storage: [value: firstDetail.storage]]]] }
    Map childPage = childHarness.confluenceOverviewRead(childFactory, '21')
    verify(childCalls.last() == '/rest/api/content/21?expand=body.storage,version,space' &&
        overviewClass.detail(childPage.storage, 'jira').sections == firstDetail.sections, 'a child body read over the link parses to its exported sections')
    String callSource = source.substring(source.indexOf('Map<String, Object> confluenceCall('),
        source.indexOf('Map<String, Object> confluenceSpaces('))
    def failureHarness = new GroovyShell(getClass().classLoader).evaluate('''
import groovy.json.JsonSlurper
class CredentialsRequiredException extends Exception {}
class Request { enum MethodType { GET, PUT } }
class ApplicationLinkRequestFactory {
    String response
    def createRequest(method, url) {
        [addHeader: { a, b -> }, setConnectionTimeout: { a -> }, setSoTimeout: { a -> },
         setRequestBody: { a -> }, execute: { -> response }]
    }
}
''' + callSource + '\nreturn this')
    def failureFactory = failureHarness.class.classLoader.loadClass('ApplicationLinkRequestFactory').getDeclaredConstructor().newInstance()
    def putMethod = failureHarness.class.classLoader.loadClass('Request$MethodType').enumConstants.find { it.toString() == 'PUT' }
    [409, 500, 408].each { int status ->
        failureFactory.response = groovy.json.JsonOutput.toJson([statusCode: status, message: 'Synthetic error'])
        Map failure = failureHarness.confluenceCall(failureFactory, putMethod, '/rest/api/content/10', 'body')
        verify(failure.ok == false && (failure.refused == true) == (status == 409),
            'only a known non-write HTTP response confirms refusal: ' + status)
    }
}
def helpers = { String endpoint ->
    String source = new File(repo, endpoint).getText('UTF-8')
    source.substring(source.indexOf('class ConfigOverview {'), source.indexOf('/* What a remark read', source.indexOf('class ConfigOverview {')))
}
verify(helpers('dist/jira/jiraDCprojectConfig.groovy') == helpers('dist/confluence/confluenceDCspaceConfig.groovy'), 'both endpoints ship identical overview helpers')
println 'OVERVIEW ' + product + ': ' + checks + ' checks passed'
