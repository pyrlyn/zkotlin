"""Check relative links in compiler setup and contributor documentation."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


class DocumentationTest(unittest.TestCase):
    def test_managed_targets_in_plan(self):
        plan = (ROOT / "docs/PLAN.md").read_text(encoding="utf-8")
        for target, guide in (("js", "js-target.md"), ("jvm", "jvm.md")):
            with self.subTest(target=target):
                self.assertIn(f"[`--target={target}`]({guide})", plan)

    def test_local_links(self):
        for name in ("AGENTS.md", "compiler/docs/ARCHITECTURE.md", "docs/toolchain.md", "docs/PLAN.md"):
            page = ROOT / name
            for link in re.findall(r"\]\(([^)#\s]+)", page.read_text(encoding="utf-8")):
                if "://" not in link:
                    with self.subTest(page=name, link=link):
                        self.assertTrue((page.parent / link).exists())


if __name__ == "__main__":
    unittest.main()
