"""Catalog validator and importer checks; no network, model or Android SDK required."""

import contextlib
import io
import json
import tempfile
import unittest
import urllib.request
from datetime import UTC, datetime
from pathlib import Path
from unittest.mock import patch

import import_catalog_model as importer
import validate_model_catalog as validator

REPOSITORY = Path(__file__).resolve().parent.parent
REVISION = "0123456789abcdef0123456789abcdef01234567"
TRANSDUCER = {
    "encoder": "encoder.onnx",
    "decoder": "decoder.onnx",
    "joiner": "joiner.onnx",
    "tokens": "tokens.txt",
    "featureDim": 80,
}
METHOD = {
    "inputs": [{"dtype": 6, "shape": [1, 16]}],
    "outputs": [{"dtype": 4, "shape": []}],
}
METHODS = dict.fromkeys(validator.GEOMETRY_METHODS, METHOD)
GEOMETRY = {"methods": METHODS, "sha256": "a" * 64}
ENGINES = {
    "transcribe_cpp": {"modelFile": "m.gguf", "minSamples": 0, "chunkSeconds": None},
    "tinyasr": {"modelFile": "m.tzf.gz", "vadFile": "vad.onnx.gz"},
    "sherpa_offline_transducer": TRANSDUCER,
    "sherpa_online_transducer": {**TRANSDUCER, "featureDim": 128},
    "sherpa_offline_cohere": {
        "encoder": "encoder.onnx",
        "decoder": "decoder.onnx",
        "tokens": "tokens.txt",
        "chunkSeconds": 35,
    },
    "asr4all": {
        "pteFile": "e.pte",
        "metadataFile": "metadata.json",
        "geometry": GEOMETRY,
    },
    "moonshine": {"arch": "small_streaming"},
    "parakeet_redux": {"modelFile": "redux.gguf"},
    "phonon": {},
    "whistle": {"modelFile": "whistle.cact"},
}


def artifact(name):
    return {
        "name": name,
        "url": f"https://huggingface.co/example/model/resolve/{REVISION}/{name}?download=true",
        "sizeBytes": 10,
        "sha256": "a" * 64,
    }


def model(engine):
    config = ENGINES[engine]
    names = [
        value for value in config.values() if isinstance(value, str) and "." in value
    ]
    return {
        "id": engine,
        "cardId": "family",
        "familyGroup": "Example",
        "engine": engine,
        "minEngineVersion": "1.2.0",
        "requiredCapabilities": [],
        "runtimeId": engine,
        "variantId": None,
        "version": REVISION,
        "directoryName": f"{engine}-model",
        "displayName": "Example",
        "description": "An example.",
        "source": "Example",
        "licenseAttribution": "MIT",
        "infoUrl": "https://example.org/model",
        "runtimeSummary": None,
        "experimental": True,
        "transcription": "final_only",
        "recognitionLanguages": "English",
        "performanceClass": "unmeasured",
        "languagePolicy": {"type": "fixed", "code": "en"},
        "hasBuiltInCleanup": False,
        "assumeEnglishForS1WhenUndetected": False,
        "runtimeConfig": json.loads(json.dumps(config)),
        "artifacts": [artifact(name) for name in names or ["weights.bin"]],
        "archive": None,
        "archiveRoot": None,
        "completionMarker": ".download_complete",
    }


def catalog(*engines):
    return {
        "schemaVersion": 1,
        "catalogVersion": 2026122901,
        "publishedAt": "2026-12-29T16:30:00Z",
        "cards": [
            {
                "id": "family",
                "familyGroup": "Example",
                "displayName": "Example",
                "description": "An example.",
                "transcription": "final_only",
                "recognitionLanguages": "English",
            }
        ],
        "models": [model(engine) for engine in engines or ENGINES],
    }


def validate(value):
    return validator.validate_catalog(json.dumps(value).encode())


class ValidateCatalogTest(unittest.TestCase):
    def assert_rejected(self, value, pattern):
        self.assertRegex("\n".join(validate(value)), pattern)

    def assert_model_rejected(self, engine, pattern, /, **changes):
        value = catalog(engine)
        value["models"][0].update(changes)
        self.assert_rejected(value, pattern)

    def assert_config_rejected(self, engine, pattern, **changes):
        self.assert_model_rejected(
            engine, pattern, runtimeConfig={**ENGINES[engine], **changes}
        )

    def test_every_engine_is_accepted(self):
        self.assertEqual(validate(catalog()), [])

    def test_optional_model_fields_can_be_left_out(self):
        value = catalog("whistle")
        for name in validator.MODEL_OPTIONAL:
            del value["models"][0][name]
        self.assertEqual(validate(value), [])

    def test_catalog_fields(self):
        for name, bad in (
            ("schemaVersion", 2),
            ("schemaVersion", True),
            ("schemaVersion", "1"),
            ("catalogVersion", 0),
            ("catalogVersion", -1),
            ("catalogVersion", 2**31),
            ("publishedAt", "2026-12-29T16:30:00+01:00"),
            ("publishedAt", "2026-13-29T16:30:00Z"),
            ("models", []),
            ("cards", None),
        ):
            with self.subTest(name=name, bad=bad):
                self.assert_rejected(
                    {**catalog(), name: bad}, rf"catalog\.{name}: must be"
                )

    def test_malformed_input_is_reported_and_never_crashes(self):
        for data in (b"", b"[]", b"{", b"\xff", b"[" * 100_000):
            with self.subTest(data=data[:4]):
                self.assertTrue(validator.validate_catalog(data))
        for name in [*validator.MODEL, *validator.MODEL_OPTIONAL]:
            for bad in (None, 5, [], [[]], {}, {"type": []}, ""):
                value = catalog("asr4all")
                value["models"][0][name] = bad
                with self.subTest(name=name, bad=bad):
                    self.assertIsInstance(validate(value), list)

    def test_all_errors_are_listed(self):
        value = catalog("whistle", "tinyasr")
        value["models"][0]["id"] = "Bad ID"
        value["models"][1]["cardId"] = "gone"
        del value["cards"][0]["description"]
        self.assertEqual(len(validate(value)), 3)

    def test_unknown_field_is_rejected_as_a_probable_typo(self):
        self.assert_model_rejected(
            "whistle", "minEngineVerison: unknown", minEngineVerison="1.0.0"
        )

    def test_cards_and_duplicates(self):
        self.assert_model_rejected("whistle", "no card has id 'gone'", cardId="gone")
        value = catalog("whistle")
        del value["models"][0]["cardId"]
        self.assert_rejected(value, "cardId: missing")
        for field in ("id", "directoryName"):
            value = catalog("whistle", "tinyasr")
            value["models"][1][field] = value["models"][0][field]
            self.assert_rejected(value, f"models: duplicate {field}")
        value = catalog("whistle")
        value["cards"] *= 2
        self.assert_rejected(value, "cards: duplicate id")
        self.assert_model_rejected(
            "phonon",
            "artifacts: duplicate name",
            artifacts=[artifact("a"), artifact("a")],
        )

    def test_path_traversal(self):
        for name in ("../x", "a/b", "a\\b", ".", "..", "", " "):
            with self.subTest(name=name):
                self.assert_model_rejected(
                    "whistle", "directoryName: must", directoryName=name
                )
                self.assert_model_rejected(
                    "whistle", "completionMarker: must", completionMarker=name
                )
                self.assert_model_rejected(
                    "phonon", r"artifacts\[0\]\.name: must", artifacts=[artifact(name)]
                )

    def test_artifact_urls(self):
        for url in (
            "http://huggingface.co/x",
            "https://example.com/x",
            "https://huggingface.co.evil.com/x",
            "https://cdn.huggingface.co/x",
            "https://huggingface.co@evil.com/x",
            "https://user@huggingface.co/x",
            "https://huggingface.co:8443/x",
            "https://evil.com\\@huggingface.co/x",
            "https://huggingface.co\\.evil.com/x",
            "https://huggingface.co/x\n",
            "https://evil.com?huggingface.co/x",
            None,
        ):
            with self.subTest(url=url):
                self.assert_model_rejected(
                    "phonon", r"\.url: must", artifacts=[{**artifact("a"), "url": url}]
                )

    def test_artifact_hash_and_size(self):
        for field, bad in (
            ("sha256", "A" * 64),
            ("sha256", "a" * 63),
            ("sha256", "a" * 64 + "\n"),
            ("sizeBytes", 0),
            ("sizeBytes", -1),
            ("sizeBytes", 1.5),
            ("sizeBytes", True),
        ):
            with self.subTest(field=field, bad=bad):
                self.assert_model_rejected(
                    "phonon",
                    rf"\.{field}: must",
                    artifacts=[{**artifact("a"), field: bad}],
                )

    def test_archive_and_root_come_together(self):
        archive = artifact("model.tar.gz")
        value = catalog("phonon")
        value["models"][0].update(archive=archive, archiveRoot="weights")
        self.assertEqual(validate(value), [])
        self.assert_model_rejected("phonon", "must be set together", archive=archive)
        self.assert_model_rejected(
            "phonon", "must be set together", archiveRoot="weights"
        )
        self.assert_model_rejected(
            "phonon",
            r"archive\.sizeBytes",
            archive={**archive, "sizeBytes": 0},
            archiveRoot="w",
        )

    def test_versions_and_info_url(self):
        for bad in ("1", "1.2", "v1.2.3", "1.2.3-beta", 1):
            self.assert_model_rejected(
                "whistle", "minEngineVersion: must", minEngineVersion=bad
            )
        self.assert_model_rejected(
            "whistle", "infoUrl: must", infoUrl="http://example.org"
        )
        self.assert_model_rejected("whistle", "engine: must", engine="whisper_ggml")

    def test_language_policies(self):
        codes = ["en", "pt-BR"]
        for good in (
            {"type": "auto_only", "codes": codes, "reportsDetectedLanguage": True},
            {"type": "select_required", "codes": codes, "defaultCode": "pt-BR"},
            {"type": "select_or_auto", "codes": codes, "defaultCode": "auto"},
        ):
            value = catalog("whistle")
            value["models"][0]["languagePolicy"] = good
            self.assertEqual(validate(value), [])
        for bad, pattern in (
            ({"type": "fixed"}, "code: required"),
            ({"type": "any", "codes": codes}, "type: must"),
            ({"type": "auto_only"}, "codes: must not be empty"),
            ({"type": "select_required", "codes": []}, "codes: must not be empty"),
            (
                {"type": "select_required", "codes": ["English"]},
                "codes: must be a list",
            ),
            ({"type": "select_required", "codes": ["en", "en"]}, "duplicate"),
            (
                {"type": "select_required", "codes": codes, "defaultCode": "fr"},
                "not in codes",
            ),
            (
                {"type": "select_required", "codes": codes, "defaultCode": "auto"},
                "not in codes",
            ),
            (
                {"type": "select_or_auto", "codes": codes, "defaultCode": "fr"},
                "not in codes",
            ),
        ):
            with self.subTest(bad=bad):
                self.assert_model_rejected("whistle", pattern, languagePolicy=bad)

    def test_runtime_config_files_must_be_artifacts(self):
        for engine, config in ENGINES.items():
            for key in validator.ENGINE_FILES[engine]:
                with self.subTest(engine=engine, key=key):
                    self.assert_config_rejected(
                        engine, f"{key}: must be the name", **{key: "x"}
                    )
                    without = {
                        name: value for name, value in config.items() if name != key
                    }
                    self.assert_model_rejected(
                        engine, f"{key}: must", runtimeConfig=without
                    )
        for engine in ("parakeet_redux", "phonon", "whistle"):
            self.assert_config_rejected(engine, "modelFile: must", modelFile="x")

    def test_runtime_config_values(self):
        for engine, key, values in (
            ("transcribe_cpp", "minSamples", (-1, "320")),
            ("transcribe_cpp", "chunkSeconds", (0, 1.5)),
            ("transcribe_cpp", "maxThreads", (0, 17, True)),
            ("sherpa_offline_transducer", "featureDim", (64, "80", 80.0, None)),
            ("sherpa_online_transducer", "featureDim", (64, None)),
            ("sherpa_offline_cohere", "chunkSeconds", (0, None)),
            ("moonshine", "arch", ("large", None)),
        ):
            for bad in values:
                with self.subTest(engine=engine, key=key, bad=bad):
                    self.assert_config_rejected(engine, f"{key}: must", **{key: bad})

    def test_asr4all_geometry(self):
        for geometry, pattern in (
            ({**GEOMETRY, "sha256": "b" * 64}, "does not match the pteFile"),
            ({"sha256": "a" * 64}, "methods: must be an object"),
            ({**GEOMETRY, "methods": {"pcec_c16": METHOD}}, r"stream_c16r4: missing"),
            (
                {
                    **GEOMETRY,
                    "methods": {**METHODS, "vad_dft": {"inputs": [{}]}},
                },
                r"vad_dft\.inputs: must list",
            ),
            ([], "geometry: must be an object"),
        ):
            with self.subTest(pattern=pattern):
                self.assert_config_rejected("asr4all", pattern, geometry=geometry)
        value = catalog("asr4all")
        del value["models"][0]["runtimeConfig"]["geometry"]
        self.assertEqual(validate(value), [])

    def test_shipped_geometry_file_matches_the_rules(self):
        path = REPOSITORY / "app/src/main/assets/asr4all-geometry.json"
        for variant, geometry in json.loads(path.read_bytes()).items():
            errors = []
            validator.check_geometry(geometry, geometry["sha256"], variant, errors)
            self.assertEqual(errors, [])

    def test_repository_catalog_when_present(self):
        path = REPOSITORY / "catalog/v1/models.json"
        if not path.exists():
            self.skipTest("catalog/v1/models.json does not exist yet")
        self.assertEqual(validator.validate_catalog(path.read_bytes()), [])


class CommandLineTest(unittest.TestCase):
    def run_main(self, data, *arguments, asset=None):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "models.json"
            path.write_bytes(data)
            if asset is not None:
                bundled = Path(temporary) / "bundled.json"
                bundled.write_bytes(asset)
                arguments = ("--bundled-asset", str(bundled), *arguments)
            output = io.StringIO()
            with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                code = validator.main([*arguments, str(path)])
            return code, output.getvalue()

    def test_size_limit(self):
        data = json.dumps(catalog()).encode()
        padded = data + b" " * (validator.MAX_BYTES + 1 - len(data))
        self.assertEqual(self.run_main(padded[:-1])[0], 0)
        code, output = self.run_main(padded)
        self.assertEqual(code, 1)
        self.assertIn("over the 524288 byte limit", output)
        self.assertEqual(self.run_main(data, "--max-bytes", "10")[0], 1)

    def test_bundled_asset_must_be_identical(self):
        data = json.dumps(catalog()).encode()
        self.assertEqual(self.run_main(data, asset=data)[0], 0)
        code, output = self.run_main(data, asset=data + b"\n")
        self.assertEqual(code, 1)
        self.assertIn("differs from", output)

    def test_missing_file_is_reported(self):
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(validator.main(["does-not-exist.json"]), 1)


class Response(io.BytesIO):
    def __init__(self, status=200, **headers):
        super().__init__()
        self.status = status
        self.headers = {
            name.replace("_", "-"): value for name, value in headers.items()
        }


class DownloadCheckTest(unittest.TestCase):
    def check(self, *results):
        with (
            patch.object(
                urllib.request.OpenerDirector, "open", side_effect=results
            ) as opened,
            patch.object(validator.time, "sleep"),
        ):
            return validator.check_url(artifact("a")), opened.call_count

    def test_status_and_size(self):
        self.assertEqual(self.check(Response(Content_Length="10")), (None, 1))
        self.assertEqual(self.check(Response()), (None, 1))
        self.assertIn(
            "server reports 11 bytes", self.check(Response(Content_Length="11"))[0]
        )
        self.assertIn("HTTP 206", self.check(Response(status=206))[0])

    def test_network_failures_are_retried(self):
        self.assertEqual(self.check(OSError("reset"), Response()), (None, 2))
        self.assertEqual(self.check(*[OSError("reset")] * 3), ("reset", 3))

    def test_archive_replaces_its_artifacts(self):
        value = catalog("phonon", "whistle")
        value["models"][0].update(
            archive=artifact("model.tar.gz"), archiveRoot="weights"
        )
        with patch.object(validator, "check_url", return_value="HTTP 404") as check:
            errors = validator.check_urls(value)
        names = [call.args[0]["name"] for call in check.call_args_list]
        self.assertEqual(names, ["model.tar.gz", "whistle.cact"])
        self.assertEqual(len(errors), 2)

    def redirect(self, url, target, **headers):
        request = urllib.request.Request(url, method="HEAD")
        headers = {name.replace("_", "-"): value for name, value in headers.items()}
        handler = validator.CheckedRedirects(url, "a" * 64)
        return handler.redirect_request(request, None, 302, "Found", headers, target)

    def test_redirects(self):
        hugging_face, github = "https://huggingface.co/x", "https://github.com/x"
        for url, target in (
            (hugging_face, "https://us.aws.cdn.hf.co/xet-bridge-us/x"),
            (hugging_face, "https://cas-bridge.xethub.hf.co/x"),
            (hugging_face, "https://cdn-lfs.huggingface.co/x"),
            (github, "https://release-assets.githubusercontent.com/x"),
        ):
            with self.subTest(target=target):
                self.assertEqual(self.redirect(url, target).get_method(), "HEAD")
        for url, target in (
            (hugging_face, "https://evil.com/x"),
            (hugging_face, "https://evilhf.co/x"),
            (hugging_face, "https://cdn.hf.co.evil.com/x"),
            (hugging_face, "http://cdn-lfs.huggingface.co/x"),
            (github, "https://us.aws.cdn.hf.co/x"),
        ):
            with (
                self.subTest(target=target),
                self.assertRaisesRegex(ValueError, "not allowed"),
            ):
                self.redirect(url, target)

    def test_hugging_face_hash_must_match(self):
        url, target = "https://huggingface.co/x", "https://us.aws.cdn.hf.co/x"
        self.redirect(url, target, X_Linked_ETag=f'"{"a" * 64}"')
        self.redirect(url, target, X_Linked_ETag=f'"{"b" * 40}"')
        with self.assertRaisesRegex(ValueError, "reports SHA-256 b"):
            self.redirect(url, target, X_Linked_ETag=f'"{"b" * 64}"')


HANDY = {
    "models": [
        {
            "id": "Example-ASR_1B",
            "name": "Example ASR 1B",
            "repository": "handy-computer/Example-ASR_1B-gguf",
            "revision": REVISION,
            "license": "apache-2.0",
            "languages": ["de", "en"],
            "capabilities": {"streaming": False, "languageDetection": False},
            "maxAudioSeconds": 377.4,
            "longFormStrategy": "hard-cap",
            "role": "asr",
            "minEngine": "0.6.0",
            "files": {
                "Q4_K_M": {"filename": "e-Q4_K_M.gguf", "size": 7, "sha256": "c" * 64}
            },
        }
    ]
}
TINYASR = {
    "sha": REVISION,
    "siblings": [
        {"rfilename": f"models/{name}", "lfs": {"sha256": "d" * 64, "size": 9}}
        for name in ("fr-de.tzf.gz", "silero_vad.onnx.gz")
    ],
}
NOW = datetime(2026, 12, 30, 8, tzinfo=UTC)


class ImportTest(unittest.TestCase):
    def handy(self, quant="Q4_K_M", license_text=None, **changes):
        source = {"models": [{**HANDY["models"][0], **changes}]}
        with contextlib.redirect_stderr(io.StringIO()):
            return importer.handy_model(source, "Example-ASR_1B", quant, license_text)

    def test_handy_entry(self):
        entry = self.handy()
        self.assertEqual(entry["id"], "example-asr_1b-q4")
        self.assertEqual(entry["runtimeConfig"]["chunkSeconds"], 377)
        self.assertEqual(
            entry["languagePolicy"],
            {
                "type": "select_required",
                "codes": ["de", "en"],
                "defaultCode": "en",
                "reportsDetectedLanguage": False,
            },
        )
        self.assertIn(
            f"/resolve/{REVISION}/e-Q4_K_M.gguf", entry["artifacts"][0]["url"]
        )
        self.assertEqual(self.handy(languages=["ru"])["languagePolicy"]["code"], "ru")
        self.assertEqual(entry["transcription"], "final_only")
        self.assertEqual(entry["requiredCapabilities"], [])
        self.assertIn("after you stop recording", entry["description"])

    def test_handy_streaming_entry(self):
        entry = self.handy(
            capabilities={"streaming": True, "languageDetection": True},
            longFormStrategy="chunked-unbounded",
        )
        self.assertEqual(entry["languagePolicy"]["defaultCode"], "auto")
        self.assertEqual(entry["transcription"], "live")
        self.assertEqual(entry["requiredCapabilities"], ["streaming"])
        self.assertIn("as you speak", entry["description"])
        self.assertNotIn("after you stop recording", entry["description"])
        after = importer.insert_model(catalog("whistle"), entry, NOW)
        self.assertEqual(validate(after), [])
        self.assertEqual(after["cards"][-1]["transcription"], "live")

    def test_handy_capped_streaming_stays_final_only(self):
        source = {
            "models": [
                {
                    **HANDY["models"][0],
                    "capabilities": {"streaming": True, "languageDetection": False},
                }
            ]
        }
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            entry = importer.handy_model(source, "Example-ASR_1B", "Q4_K_M", None)
        self.assertEqual(entry["transcription"], "final_only")
        self.assertEqual(entry["requiredCapabilities"], [])
        self.assertEqual(entry["runtimeConfig"]["chunkSeconds"], 377)
        self.assertIn("after you stop recording", entry["description"])
        self.assertIn("final_only", stderr.getvalue())

    def test_handy_refusals(self):
        for changes, pattern in (
            ({"role": "vad"}, "does not transcribe"),
            ({"quant": "Q8_0"}, "no Q8_0 file"),
            ({"license": "other"}, "custom licence"),
            ({"revision": "main"}, "not pinned"),
            ({"id": "else"}, "No model"),
        ):
            with (
                self.subTest(pattern=pattern),
                self.assertRaisesRegex(importer.ImportFailure, pattern),
            ):
                self.handy(**changes)
        licensed = self.handy(license="other", license_text="FunASR Model License")
        self.assertIn("FunASR Model License", licensed["licenseAttribution"])

    def test_tinyasr_entry(self):
        entry = importer.tinyasr_model(TINYASR, "fr-de", ["fr", "de"])
        self.assertEqual(entry["recognitionLanguages"], "French and German")
        self.assertEqual(entry["transcription"], "live")
        # Apps without live TinyASR must keep the entry they know.
        self.assertEqual(entry["requiredCapabilities"], ["streaming"])
        self.assertEqual(entry["languagePolicy"]["defaultCode"], "fr")
        self.assertEqual(entry["version"], REVISION)
        with self.assertRaisesRegex(importer.ImportFailure, "no models/ja.tzf.gz"):
            importer.tinyasr_model(TINYASR, "ja", ["ja"])

    def test_insert_adds_the_model_and_its_card(self):
        before = catalog("whistle")
        after = importer.insert_model(before, self.handy(), NOW)
        self.assertEqual(validate(after), [])
        self.assertEqual(len(before["models"]), 1)
        self.assertEqual(
            [card["id"] for card in after["cards"]], ["family", "example-asr_1b"]
        )
        self.assertEqual(after["catalogVersion"], 2026123001)
        self.assertEqual(after["publishedAt"], "2026-12-30T08:00:00Z")
        self.assertIsNone(importer.insert_model(after, self.handy(), NOW))

    def test_update_keeps_reviewed_fields(self):
        before = importer.insert_model(catalog("whistle"), self.handy(), NOW)
        before["models"][1].update(runtimeId="legacy", description="Reviewed text.")
        before["models"][1]["runtimeConfig"]["maxThreads"] = 2
        file = {"Q4_K_M": {"filename": "new.gguf", "size": 8, "sha256": "e" * 64}}
        after = importer.insert_model(
            before, self.handy(revision="f" * 40, files=file), NOW
        )
        updated = after["models"][1]
        self.assertEqual(validate(after), [])
        self.assertEqual(after["catalogVersion"], before["catalogVersion"] + 1)
        self.assertEqual(
            (updated["runtimeId"], updated["description"]), ("legacy", "Reviewed text.")
        )
        self.assertEqual(updated["version"], "f" * 40)
        self.assertEqual(updated["runtimeConfig"]["modelFile"], "new.gguf")
        self.assertEqual(updated["runtimeConfig"]["maxThreads"], 2)

    def test_invalid_result_never_replaces_the_catalog(self):
        value = catalog("whistle")
        value["models"][0]["directoryName"] = "tinyasr-fr-de"  # Taken by another model.
        data = json.dumps(value).encode()
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "models.json"
            path.write_bytes(data)
            arguments = [
                "--source",
                "tinyasr",
                "--variant",
                "fr-de",
                "--languages",
                "fr,de",
            ]
            output = io.StringIO()
            with (
                patch.object(importer, "fetch_json", return_value=TINYASR),
                contextlib.redirect_stderr(output),
            ):
                self.assertEqual(
                    importer.main([*arguments, "--insert-into", str(path)]), 1
                )
            self.assertIn("duplicate directoryName", output.getvalue())
            self.assertEqual(path.read_bytes(), data)


if __name__ == "__main__":
    unittest.main()
