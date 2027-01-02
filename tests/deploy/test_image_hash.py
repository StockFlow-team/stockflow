import hashlib
import unittest
from unittest import mock

import support  # noqa: F401
import image_hash
from common import Failure

DOCKERFILE = """# CI packaging
FROM base:1 AS packaged
RUN shared

FROM packaged AS patched
RUN patches

FROM patched AS catalog
COPY start-catalog

FROM patched AS inventory
COPY start-inventory
"""
FILES = {
    "infrastructure/docker/Dockerfile.ci": DOCKERFILE,
    "contracts/proto/catalog/v1/catalog.proto": "message",
    "contracts/events/stock.json": "{}",
    "services/catalog/build.gradle.kts": 'proto { srcDir("../../contracts/proto/catalog/v1") }',
    "services/catalog/src/main/java/App.java": "class App {}",
    "services/catalog/src/test/java/AppTest.java": "class AppTest {}",
    "services/catalog/README.md": "Catalog",
    "services/catalog/Dockerfile": "FROM local",
    "services/catalog/scripts/New-LocalToken.ps1": "token",
    "services/inventory/build.gradle.kts": "plugins {}",
    "services/inventory/src/main/resources/application.yml": "port: 1",
}


class Repository:
    """Answers the two read-only Git commands of the script from a dictionary."""

    def __init__(self, files):
        self.files = files

    def __call__(self, *arguments):
        if arguments[0] == "show":
            return self.files[arguments[1].split(":", 1)[1]]
        path = arguments[-1]
        return "\n".join(
            f"100644 blob {hashlib.sha1(content.encode()).hexdigest()}\t{name}"
            for name, content in self.files.items() if name.startswith(path))


class ImageHashTest(unittest.TestCase):
    def tags(self, **changes):
        files = {**FILES, **{name.replace("__", "/"): content for name, content in changes.items()}}
        with mock.patch.object(image_hash, "git", Repository(files)):
            return image_hash.tags("HEAD")

    def changed(self, name, content):
        before, files = self.tags(), {**FILES, name: content}
        with mock.patch.object(image_hash, "git", Repository(files)):
            after = image_hash.tags("HEAD")
        return {service for service in after if after[service] != before.get(service)}

    def test_tests_and_documentation_do_not_change_it(self):
        for name in ("services/catalog/src/test/java/AppTest.java", "services/catalog/README.md", "services/catalog/Dockerfile",
                     "services/catalog/scripts/New-LocalToken.ps1", "services/catalog/src/test/resources/new.json",
                     "contracts/events/stock.json", "docs/runbook.md"):
            self.assertEqual(self.changed(name, "another"), set(), name)

    def test_production_files_change_only_their_service(self):
        self.assertEqual(self.changed("services/catalog/src/main/java/App.java", "class App { int a; }"), {"catalog"})
        self.assertEqual(self.changed("services/inventory/build.gradle.kts", "plugins { java }"), {"inventory"})
        self.assertEqual(self.changed("services/inventory/gradle.properties", "a=b"), {"inventory"})

    def test_a_contract_changes_only_the_services_that_read_it(self):
        self.assertEqual(self.changed("contracts/proto/catalog/v1/catalog.proto", "message 2"), {"catalog"})

    def test_packaging_changes_the_services_that_use_the_stage(self):
        name = "infrastructure/docker/Dockerfile.ci"
        self.assertEqual(self.changed(name, DOCKERFILE.replace("start-catalog", "start-catalog-2")), {"catalog"})
        self.assertEqual(self.changed(name, DOCKERFILE.replace("RUN patches", "RUN newer patches")), {"catalog", "inventory"})
        self.assertEqual(self.changed(name, DOCKERFILE + "\nFROM patched AS billing\nCOPY start-billing\n"), set())

    def test_a_missing_contract_stops(self):
        files = {name: content for name, content in FILES.items() if "proto/catalog" not in name}
        with mock.patch.object(image_hash, "git", Repository(files)), self.assertRaises(Failure):
            image_hash.tags("HEAD")

    def test_this_repository_has_eight_services(self):
        tags = image_hash.tags("HEAD")
        self.assertEqual(len(tags), 8)
        self.assertEqual(len(set(tags.values())), 8)
        for tag in tags.values():
            self.assertRegex(tag, r"^src-[0-9a-f]{40}$")


if __name__ == "__main__":
    unittest.main()
