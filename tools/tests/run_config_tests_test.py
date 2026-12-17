"""tools/run-config-tests.py: runs the configuration suites the way CI does.

The runner shells out to node and groovy for everything it checks, so this
test replaces subprocess.run and asserts on the commands it would run and on
the suites it writes: those have to be cut from the generated files under
dist/, which the runner first proves current.

    python3 -m unittest discover -s tools/tests -p '*_test.py'
"""
import runpy
import subprocess
import unittest
from pathlib import Path
from unittest import mock

REPO = Path(__file__).resolve().parent.parent.parent
RUNNER = REPO / "tools" / "run-config-tests.py"


class RunConfigTests(unittest.TestCase):

    def run_runner(self, fail_on=None):
        calls = []
        suites = {}

        def fake_run(command, cwd, check):
            calls.append(command)
            self.assertEqual(Path(cwd), REPO)
            self.assertTrue(check)
            for argument in command:
                if argument.endswith("-suite.groovy"):
                    suites[Path(argument).name] = Path(argument).read_text(encoding="utf-8")
            if fail_on is not None and fail_on in command:
                raise subprocess.CalledProcessError(1, command)
            return subprocess.CompletedProcess(command, 0)

        with mock.patch.object(subprocess, "run", fake_run):
            runpy.run_path(str(RUNNER), run_name="__main__")
        return calls, suites

    def test_checks_the_generated_files_first_and_tests_them(self):
        calls, suites = self.run_runner()
        self.assertEqual(calls[0], ["node", "tools/build-config-endpoints.mjs", "--check"])
        for endpoint in ("dist/jira/jiraDCprojectConfig.groovy", "dist/confluence/confluenceDCspaceConfig.groovy"):
            self.assertIn(["groovy", "tools/parsecheck.groovy", endpoint], calls)
            self.assertIn(["groovy", "tools/scopecheck.groovy", endpoint], calls)
            self.assertIn(["groovy", "tools/config-overview-typecheck.groovy", endpoint], calls)
        self.assertEqual(calls[-1][-1], "confluence/tests/confluenceDCspaceConfig.transaction.tests.groovy")
        self.assertEqual(sorted(suites), ["confluence-suite.groovy", "jira-suite.groovy"])
        for name, product in (("jira-suite.groovy", "jira"), ("confluence-suite.groovy", "confluence")):
            generated = (REPO / "dist" / product).glob("*Config.groovy").__next__().read_text(encoding="utf-8")
            block = generated[generated.index("class Pc {"):generated.index(" * END OF THE")]
            self.assertIn(block[:2000], suites[name])
            self.assertNotIn("// @include", suites[name])

    def test_stops_when_the_generated_files_are_stale(self):
        with self.assertRaises(subprocess.CalledProcessError):
            self.run_runner(fail_on="--check")


if __name__ == "__main__":
    unittest.main()
