import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]


class Docs(unittest.TestCase):
    def test_every_open_task_is_in_the_list_of_phone_checks(self):
        rows = re.findall(r"^\| (P\d+-\d+) \|[^|]*\| ([A-Z ]+) \|", (ROOT / "PROGRESS.md").read_text(encoding="utf-8"), re.M)
        listed = set(re.findall(r"P\d+-\d+", (ROOT / "docs/PHONE_CHECKS.md").read_text(encoding="utf-8")))
        self.assertGreater(len(rows), 100, "the table of PROGRESS.md was not understood")
        self.assertEqual([], [task for task, state in rows if state.strip() == "IN PROGRESS" and task not in listed])
        self.assertEqual([], sorted(listed - {task for task, _ in rows}), "no such task")


if __name__ == "__main__":
    unittest.main()
