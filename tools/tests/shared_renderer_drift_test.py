"""tools/shared-renderer-drift.py: the guard that the renderers duplicated
between the Jira and the Confluence endpoint have not drifted apart.

The checker reads the two endpoints named in its ENDPOINTS list. These tests
point that list, and the function lists it compares, at small fixture
endpoints in a temporary directory, so every verdict - identical, allowed,
declared, drifted, missing - is asserted on code written for the purpose.

    python3 -m unittest discover -s tools/tests -p '*_test.py'
"""
import contextlib
import importlib.util
import io
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

REPO = Path(__file__).resolve().parent.parent.parent
TOOL = REPO / "tools" / "shared-renderer-drift.py"


def load_tool():
    spec = importlib.util.spec_from_file_location("shared_renderer_drift", str(TOOL))
    assert spec is not None and spec.loader is not None, TOOL
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


drift = load_tool()

JIRA = """\
class Renderer {
    /* The Jira file explains request types here.
     * Comments may differ per product. */
    static String esc(String text) {
        // Jira example: a request type name
        return text.replace('&', '&amp;')
    }
    static String linkCell(String url) {
        return cell(url)
    }
    static String cell(String text) {
        return '<td>' + text + '</td>'
    }
    private static void headerRow(StringBuilder out) {
        out.append("<th class=\\"col-link\\">In Jira</th>")
    }
    static String flatten(Map node) {
        return node.path
    }
    static String shared(Map node) {
        return node.name
    }
    static String jiraOnly() {
        return 'jira'
    }
}
"""

CONFLUENCE = """\
class Renderer {
    static String esc(String text) {
        /* Confluence wording,
           over two lines */
        return text.replace('&',   '&amp;')
    }
    static String linkCell(String url) {
        return cell(url)
    }
    static String cell(String text) {
        return '<td>' + text + '</td>'
    }
    private static void headerRow(StringBuilder out) {
        out.append("<th class=\\"col-link\\">In Confluence</th>")
    }
    static String flatten(Map node) {
        return node.levels.join(' / ')
    }
    static String shared(Map node) {
        return node.name
    }
    static String confluenceOnly() {
        return 'confluence'
    }
}
"""


class FixtureEndpoints(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.jira = self.write("jira.groovy", JIRA)
        self.confluence = self.write("confluence.groovy", CONFLUENCE)

    def write(self, name, text):
        path = os.path.join(self.dir.name, name)
        with open(path, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(text)
        return path

    def printed(self, action):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            result = action()
        return result, out.getvalue()


class StripComments(unittest.TestCase):

    def test_keeps_executable_lines_with_whitespace_normalised(self):
        lines = [
            "  int  a =\t1  ",
            "/* one-line comment */",
            "int b = 2",
            "/* a block",
            "   int hidden = 3",
            "   ends here */ int lost = 4",
            "// a line comment",
            " * a doc line",
            "",
            "   ",
            "return a + b // trailing comments stay",
        ]
        self.assertEqual(drift.strip_comments(lines), [
            "int a = 1",
            "int b = 2",
            "return a + b // trailing comments stay",
        ])


class Extract(FixtureEndpoints):

    def test_returns_the_body_of_a_static_method_without_comments(self):
        self.assertEqual(drift.extract(self.jira, "esc"), [
            "static String esc(String text) {",
            "return text.replace('&', '&amp;')",
            "}",
        ])
        self.assertEqual(drift.extract(self.jira, "headerRow"), [
            "private static void headerRow(StringBuilder out) {",
            'out.append("<th class=\\"col-link\\">In Jira</th>")',
            "}",
        ])

    def test_matches_the_whole_name_only(self):
        self.assertEqual(drift.extract(self.jira, "cell")[0], "static String cell(String text) {")

    def test_a_method_that_is_not_there_is_none(self):
        self.assertIsNone(drift.extract(self.jira, "confluenceOnly"))
        self.assertIsNone(drift.extract(self.jira, "Renderer"))

    def test_an_unclosed_method_runs_to_the_end_of_the_file(self):
        path = self.write("cut.groovy", "static String open() {\n    return 1\n    if (x) {\n")
        self.assertEqual(drift.extract(path, "open"), ["static String open() {", "return 1", "if (x) {"])


class CompareStrict(FixtureEndpoints):

    def compare(self, name, left=None, right=None):
        base = ("jira", drift.extract(self.jira, name) if left is None else left)
        other = ("confluence", drift.extract(self.confluence, name) if right is None else right)
        return self.printed(lambda: drift.compare_strict(name, base, other, "j.groovy", "c.groovy"))

    def test_identical_and_comment_only_differences_pass_silently(self):
        for name in ("linkCell", "cell", "esc", "shared"):
            self.assertEqual(self.compare(name), (0, ""), name)

    def test_a_declared_line_pair_is_allowed(self):
        self.assertTrue(drift.allowed_pair(drift.ALLOWED[0][0], drift.ALLOWED[0][1]))
        self.assertFalse(drift.allowed_pair(drift.ALLOWED[0][1], drift.ALLOWED[0][0]))
        self.assertEqual(self.compare("headerRow"), (0, ""))

    def test_a_changed_line_fails_and_names_both_sides(self):
        failed, out = self.compare("flatten")
        self.assertEqual(failed, 1)
        self.assertEqual(out.splitlines(), [
            "::error file=c.groovy::flatten() differs from the jira endpoint beyond the declared exceptions. "
            "A change to the renderer has to reach both files.",
            "    jira only: return node.path",
            "    confluence only: return node.levels.join(' / ')",
        ])

    def test_an_allowed_pair_does_not_excuse_a_change_beside_it(self):
        left = ["static void row() {", drift.ALLOWED[0][0], "return x", "}"]
        right = ["static void row() {", drift.ALLOWED[0][1], "return y", "}"]
        failed, out = self.compare("row", left, right)
        self.assertEqual(failed, 1)
        self.assertEqual(out.splitlines()[1:], ["    jira only: return x", "    confluence only: return y"])

    def test_an_added_line_is_reported_on_its_side_only(self):
        failed, out = self.compare("cell", right=["static String cell(String text) {", "log(text)",
                                                  "return '<td>' + text + '</td>'", "}"])
        self.assertEqual(failed, 1)
        self.assertEqual(out.splitlines()[1:], ["    confluence only: log(text)"])
        failed, out = self.compare("cell", left=["static String cell(String text) {", "log(text)",
                                                 "return '<td>' + text + '</td>'", "}"])
        self.assertEqual(failed, 1)
        self.assertEqual(out.splitlines()[1:], ["    jira only: log(text)"])

    def test_a_function_missing_on_one_side_is_drift(self):
        for name, missing in (("jiraOnly", "confluence"), ("confluenceOnly", "jira")):
            failed, out = self.compare(name)
            self.assertEqual(failed, 1, name)
            self.assertEqual(out, "::error::%s() is missing from the %s endpoint. The renderer is shared by copy, "
                                  "so a function present in one and absent from the other is drift, not a "
                                  "difference.\n" % (name, missing))


class CheckDeclared(FixtureEndpoints):

    def check(self, declared):
        with mock.patch.object(drift, "DECLARED", declared):
            return self.printed(lambda: drift.check_declared(
                ("jira", self.jira), ("confluence", self.confluence), "j.groovy", "c.groovy"))

    def test_lists_every_declaration_that_still_holds(self):
        failures, out = self.check([
            ("flatten", "OP-1", "2026-01-02", "levels"),
            ("jiraOnly", None, "2026-01-03", "Jira has it"),
            ("confluenceOnly", "OP-2", "2026-01-04", "Confluence has it"),
        ])
        self.assertEqual(failures, 0)
        self.assertEqual(out.splitlines(), [
            "  OP-1     2026-01-02  flatten()           differs          levels",
            "  -        2026-01-03  jiraOnly()          jira only        Jira has it",
            "  OP-2     2026-01-04  confluenceOnly()    confluence only  Confluence has it",
        ])

    def test_a_declaration_without_a_function_fails(self):
        failures, out = self.check([("gone", "OP-3", "2026-01-05", "renamed")])
        self.assertEqual(failures, 1)
        self.assertEqual(out, "::error::gone() is declared as an exception in tools/shared-renderer-drift.py but "
                              "exists in neither endpoint. Delete the declaration or fix the name.\n")

    def test_a_declaration_that_stopped_differing_fails(self):
        failures, out = self.check([
            ("shared", "OP-4", "2026-01-06", "caught up"),
            ("esc", None, "2026-01-07", "comments only"),
            ("flatten", "OP-1", "2026-01-02", "levels"),
        ])
        self.assertEqual(failures, 2)
        lines = out.splitlines()
        self.assertEqual(lines[0], "::error file=c.groovy::shared() no longer differs between the endpoints, so the "
                                   "declared exception (OP-4) has outlived its reason. Move it into EXPORT_SHARED "
                                   "so it is compared strictly from now on.")
        self.assertIn("esc() no longer differs", lines[1])
        self.assertIn("(no ticket)", lines[1])
        self.assertTrue(lines[2].startswith("  OP-1 "), lines[2])


class Main(FixtureEndpoints):

    def run_main(self, endpoints, table=(), export=(), report=(), declared=()):
        with mock.patch.multiple(drift, ENDPOINTS=endpoints, TABLE_SHARED=list(table), EXPORT_SHARED=list(export),
                                 REPORT_SHARED=list(report), DECLARED=list(declared)):
            return self.printed(drift.main)

    def endpoints(self):
        return [("jira", self.jira), ("confluence", self.confluence)]

    def test_passes_and_counts_what_it_compared(self):
        status, out = self.run_main(self.endpoints(), table=["esc"], export=["cell", "linkCell", "headerRow"],
                                    report=["shared"], declared=[("flatten", "OP-1", "2026-01-02", "levels")])
        self.assertEqual(status, 0)
        self.assertEqual(out.splitlines(), [
            "Declared exceptions, each still verified to be one:",
            "  OP-1     2026-01-02  flatten()           differs          levels",
            "",
            "Table renderer: 1 function(s) compared.",
            "Export renderer: 3 function(s) compared.",
            "Report pass: 1 function(s) compared.",
            "Renderer identical across 2 endpoint(s), 5 function(s) compared, 2 declared exception(s).",
        ])

    def test_fails_with_the_number_of_drifted_functions(self):
        status, out = self.run_main(self.endpoints(), table=["esc", "flatten"], export=["jiraOnly"],
                                    declared=[("shared", "OP-4", "2026-01-06", "caught up")])
        self.assertEqual(status, 1)
        self.assertIn("::error file=%s::flatten() differs from the jira endpoint" % self.confluence, out)
        self.assertIn("::error::jiraOnly() is missing from the confluence endpoint", out)
        self.assertIn("shared() no longer differs", out)
        self.assertTrue(out.endswith(
            "\n3 renderer function(s) drifted. Either apply the change to both files, or declare the difference "
            "in tools/shared-renderer-drift.py with a ticket, a date and a reason.\n"), out)
        self.assertNotIn("Renderer identical", out)

    def test_an_endpoint_it_cannot_find_fails_closed(self):
        gone = os.path.join(self.dir.name, "renamed.groovy")
        status, out = self.run_main([("jira", self.jira), ("confluence", gone)], table=["esc"])
        self.assertEqual(status, 1)
        self.assertEqual(out.splitlines(), [
            "::error::%s is not in the repository. This gate compares the renderers of the shipped endpoints "
            "against each other, so an endpoint it cannot find is a comparison that did not happen. Restore the "
            "file, or correct its path in the ENDPOINTS list of tools/shared-renderer-drift.py." % gone,
        ])

    def test_the_shipped_endpoints_are_compared_by_default(self):
        self.assertEqual([path for _, path in drift.ENDPOINTS],
                         ["dist/jira/jiraDCprojectConfig.groovy", "dist/confluence/confluenceDCspaceConfig.groovy"])
        for name in drift.TABLE_SHARED + drift.EXPORT_SHARED + drift.REPORT_SHARED:
            self.assertIsNotNone(drift.extract(str(REPO / drift.ENDPOINTS[0][1]), name), name)


if __name__ == "__main__":
    unittest.main()
