"""Run with python -B scripts/test_ollama_config.py (PyYAML and Docker Compose v2+)."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[1]
CHAT = "qwen2.5:3b-instruct-q4_K_M"
EMBED = "nomic-embed-text:latest"
KEY = "OLLAMA_CHAT_MODEL"


def manifest(path):
    return next(yaml.safe_load_all((ROOT / path).read_text(encoding="utf-8")))


def compose(override=None, registry=False):
    # Render without reading a developer's private dotenv files or starting any services.
    env = {name: os.environ[name] for name in ("PATH", "SystemRoot", "USERPROFILE", "HOME",
                                               "TEMP", "TMP", "APPDATA", "LOCALAPPDATA")
           if name in os.environ}
    for key in ("DB_PASSWORD", "JWT_SECRET", "INTERNAL_API_KEY", "LOG_LAYER_DB_PASSWORD",
                "SLACK_WEBHOOK_ENCRYPTION_KEY", "DOCKER_REGISTRY_USER", "IMAGE_TAG"):
        env[key] = "fixture"
    if override is not None:
        env[KEY] = override
    with tempfile.TemporaryDirectory() as tmp:
        empty = Path(tmp) / "empty.env"
        empty.touch()
        args = ["docker", "compose", "--env-file", str(empty), "--profile", "provision",
                "-f", "docker-compose.yml"]
        if registry:
            args.extend(["-f", "docker-compose.prod.yml"])
        result = subprocess.check_output(args + ["config", "--format", "json"], cwd=ROOT, env=env)
    return json.loads(result)["services"]


class OllamaConfigTest(unittest.TestCase):
    def test_local_defaults(self):
        settings = manifest("llm-service/src/main/resources/application.yml")["spring"]["ai"]["ollama"]
        self.assertEqual(settings["chat"]["options"]["model"], "$" + "{" + KEY + ":" + CHAT + "}")
        self.assertEqual(settings["embedding"]["options"]["model"], EMBED)
        for filename in (".env.example", ".env.prod.example"):
            self.assertIn(KEY + "=" + CHAT, (ROOT / filename).read_text().splitlines())
        for filename in ("setup-local-env.ps1", "check-local-env.ps1"):
            self.assertIn(CHAT, (ROOT / "scripts" / filename).read_text(encoding="utf-8-sig"))
        self.assertIn("$workerEnvironment.OLLAMA_CHAT_MODEL", (ROOT / "scripts/start-all.ps1").read_text())

    def test_compose_defaults_and_overrides(self):
        for value, registry in ((None, False), ("", False), ("custom:fixture", False), (None, True)):
            with self.subTest(value=value, registry=registry):
                services = compose(value, registry)
                for name in ("llm-service", "ollama-model-puller"):
                    self.assertEqual(services[name]["environment"][KEY], value or CHAT)
                puller = services["ollama-model-puller"]
                self.assertEqual(puller["entrypoint"], ["/bin/sh", "-ec"])
                cmd = puller["command"][0].replace("$$", "$")
                for verb in ("pull", "show"):
                    self.assertIn(f'ollama {verb} "$OLLAMA_CHAT_MODEL"', cmd)
                    self.assertIn(f"ollama {verb} {EMBED}", cmd)

    def test_kubernetes_uses_one_configmap_key(self):
        config = manifest("k8s/01-config-and-secrets.yaml")
        self.assertEqual(config["data"][KEY], CHAT)
        job = manifest("k8s/03-infrastructure/ollama-job.yaml")["spec"]["template"]["spec"]["containers"][0]
        pod = manifest("k8s/04-apps/llm-service.yaml")["spec"]["template"]["spec"]
        gate = pod["initContainers"][0]
        for component in (job, gate, pod["containers"][0]):
            values = [var["valueFrom"]["configMapKeyRef"] for var in component["env"] if var["name"] == KEY]
            self.assertEqual(values, [{"name": config["metadata"]["name"], "key": KEY}])
        self.assertIn('ollama pull "$OLLAMA_CHAT_MODEL"', job["command"][-1])
        self.assertIn("ollama pull " + EMBED, job["command"][-1])
        for command in (job["command"][-1], gate["command"][-1]):
            self.assertIn('ollama show "$OLLAMA_CHAT_MODEL"', command)
            self.assertIn("ollama show " + EMBED, command)
        self.assertIn("exit 1", gate["command"][-1])


if __name__ == "__main__":
    unittest.main()
