"""Offline tests for generic Bot deployment tooling (tools/cc-bot and tools/bot-source-sync.mjs)."""

import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ".cc-bot-source-manifest.json"


def write(path, text, mode=0o600):
    path.parent.mkdir(exist_ok=True, parents=True)
    path.write_text(text)
    path.chmod(mode)
    return path


def snapshot(path):
    return {str(p.relative_to(path)): p.read_bytes() for p in path.rglob("*") if p.is_file()}


class BotDeployToolTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(dir=ROOT)
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.bot = self.base / "bot-prod"
        self.bot.mkdir(parents=True)
        self.env = {
            "PATH": f"{self.base}:{os.environ['PATH']}",
            "FIXTURE": str(self.base),
        }
        for key in ("CC_BOT_PRODUCTION_DIR", "CC_BOT_HMAC_SECRET"):
            self.env.pop(key, None)
        write(self.base / "docker", "#!/bin/sh\nexit 99\n", 0o755)

    def invoke(self, *cmd, success=True):
        env = {
            k: v
            for k, v in os.environ.items()
            if k not in ("CC_BOT_PRODUCTION_DIR", "CC_BOT_HMAC_SECRET")
        }
        env.update(self.env)
        proc = subprocess.run(cmd, env=env, capture_output=True, text=True, cwd=self.base)
        if (proc.returncode == 0) != success:
            self.fail(f"Unexpected exit {proc.returncode} from {Path(cmd[0]).name}: {proc.stderr}")
        self.assertFalse(re.search(r"[0-9a-f]{64}|old-sensitive", proc.stdout + proc.stderr))
        return proc.stdout

    def docker(self):
        write(
            self.base / "docker",
            """#!/bin/bash
set -eu
echo "$*" >> "$FIXTURE/operations"
case "$*" in
    *State.Running*) echo true ;;
    *"compose logs"*) cat .env ;;
    *State.Health*) echo healthy ;;
esac
""",
            0o755,
        )

    def test_requires_explicit_production_directory(self):
        self.docker()
        self.invoke("node", ROOT / "tools/bot-source-sync.mjs", "--check", success=False)
        for cmd in ("deploy", "status", "logs", "stop"):
            self.invoke(ROOT / "tools/cc-bot", cmd, "--skip-checks", success=False)

    def test_source_adoption_conflicts_and_protected_files(self):
        src = self.base / "source"
        args = (
            "node",
            ROOT / "tools/bot-source-sync.mjs",
            "--source",
            src,
            "--production",
            self.bot,
        )
        for name in [
            ".env",
            ".env.local",
            "maps.json",
            "map.yml",
            "compose.override.yml",
            "compose.override.yaml",
            "reports/a",
            "release.json",
            "node_modules/a",
            ".git/config",
            MANIFEST + ".bak",
        ]:
            write(src / name, "ignore")
            write(self.bot / name, "private")
        old = snapshot(self.bot)
        write(src / "src/a", "new")
        write(src / ".env.example", "sample")
        write(self.bot / "src/a", "existing")
        initial = snapshot(self.bot)
        self.invoke(*args, "--check", success=False)
        self.invoke(*args, "--check", "--adopt")
        self.assertTrue(snapshot(self.bot) == initial)
        self.invoke(*args, "--adopt")
        self.assertEqual((self.bot / MANIFEST).stat().st_mode & 0o777, 0o600)
        self.assertEqual((self.bot / "src/a").read_text(), "new")
        self.assertEqual((self.bot / ".env.example").read_text(), "sample")
        self.assertTrue(old.items() <= snapshot(self.bot).items())
        write(self.bot / "src/a", "manual")
        self.invoke(*args, "--adopt", success=False)
        write(self.bot / "src/a", "new")
        (src / "src/a").unlink()
        self.invoke(*args)
        self.assertFalse((self.bot / "src/a").exists())
        write(self.bot / MANIFEST, json.dumps({"version": 1, "files": {"../unsafe": "a"}}))
        self.invoke(*args, success=False)

    def test_deploy_validates_env_and_redacts_logs(self):
        self.docker()
        args = (ROOT / "tools/cc-bot", "deploy", "--production", self.bot, "--skip-checks")
        envfile = self.bot / ".env"
        secret = "CC_BOT_HMAC_SECRET=" + "é" * 16
        for content, mode in [
            (secret, 0o644),
            (secret + "\nCC_TEST_WEB_KEY_ID=override", 0o600),
            ("CC_BOT_HMAC_SECRET=" + "é" * 15, 0o600),
            ("CC_BOT_HMAC_SECRET=" + "change-me" * 4, 0o600),
        ]:
            write(envfile, content, mode)
            self.invoke(*args, success=False)
            self.assertFalse((self.bot / MANIFEST).exists())
        write(envfile, secret)
        src = self.base / "bot-source"
        for file in ("Dockerfile", "compose.yml", "package-lock.json"):
            write(src / file, "test")
        self.invoke(*args, "--source", src)
        output = self.invoke(ROOT / "tools/cc-bot", "logs", "--production", self.bot, "--no-follow")
        self.assertNotIn("é", output)
        self.assertIn("[redacted]", output)


if __name__ == "__main__":
    unittest.main()
