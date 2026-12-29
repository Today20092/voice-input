"""Validate the refreshable model catalog before it is bundled, signed or published.

python3 tools/validate_model_catalog.py [--bundled-asset PATH] [--check-urls] catalog/v1/models.json

The rules mirror docs/specs/refreshable-model-catalog.md section 5. The app skips a bad
model and keeps the rest; this check is stricter and rejects the whole file.
"""

import argparse
import http.client
import json
import re
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from pathlib import Path
from urllib.parse import urlsplit

MAX_BYTES = 512 * 1024
ARTIFACT_HOSTS = (
    "huggingface.co",
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "download.moonshine.ai",
)
# Hugging Face redirects downloads to storage hosts that change (cdn-lfs, xet, cas-bridge).
HUGGING_FACE_CDN = (".huggingface.co", ".hf.co")
# Artifact names each engine's runtimeConfig must point to.
ENGINE_FILES = {
    "transcribe_cpp": ("modelFile",),
    "tinyasr": ("modelFile", "vadFile"),
    "sherpa_offline_transducer": ("encoder", "decoder", "joiner", "tokens"),
    "sherpa_online_transducer": ("encoder", "decoder", "joiner", "tokens"),
    "sherpa_offline_cohere": ("encoder", "decoder", "tokens"),
    "asr4all": ("pteFile", "metadataFile"),
    "moonshine": (),
    "parakeet_redux": (),
    "phonon": (),
    "whistle": (),
}
MOONSHINE_ARCHS = ("tiny_streaming", "small_streaming", "medium_streaming")
GEOMETRY_METHODS = ("stream_c16r4", "pcec_c16", "pcec_c16_flush")
LANGUAGE_CODE = r"[a-z]{2,3}(-[A-Za-z0-9]{2,8})*"


def is_int(value, low, high=2**63 - 1):
    return type(value) is int and low <= value <= high


def is_text(value):
    return isinstance(value, str) and bool(value.strip())


def is_flag(value):
    return isinstance(value, bool)


def matches(pattern):
    return lambda value: isinstance(value, str) and bool(re.fullmatch(pattern, value))


def one_of(*options):
    return lambda value: isinstance(value, str) and value in options


def nullable(valid):
    return lambda value: value is None or valid(value)


def list_of(valid):
    return lambda value: isinstance(value, list) and all(map(valid, value))


def is_safe_name(value):
    return (
        is_text(value) and value not in (".", "..") and not re.search(r"[/\\]", value)
    )


def is_utc_time(value):
    if not matches(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z")(value):
        return False
    try:
        datetime.strptime(value[:19], "%Y-%m-%dT%H:%M:%S")
    except ValueError:
        return False
    return True


def is_https(value):
    return matches(r"https://[!-~]+")(value) and "\\" not in value


def is_artifact_url(value):
    # Comparing the whole authority also rejects ports, user:password@ and lookalike hosts.
    return is_https(value) and re.split(r"[/?#]", value[8:])[0] in ARTIFACT_HOSTS


def is_object(value):
    return isinstance(value, dict)


ID = (matches(r"[a-z0-9][a-z0-9._-]{0,63}"), "a lowercase id of at most 64 characters")
TEXT = (is_text, "non-blank text")
FLAG = (is_flag, "true or false")
SAFE_NAME = (is_safe_name, "a flat file name without a path")
TRANSCRIPTION = (
    one_of("live", "buffered_live", "final_only"),
    "live, buffered_live or final_only",
)
CODES = (list_of(matches(LANGUAGE_CODE)), "a list of language codes")

CATALOG = {
    "schemaVersion": (lambda value: is_int(value, 1, 1), "1"),
    # The app reads this into a 32-bit Int.
    "catalogVersion": (
        lambda value: is_int(value, 1, 2**31 - 1),
        "a positive 32-bit integer",
    ),
    "publishedAt": (is_utc_time, "a UTC time such as 2026-12-29T16:30:00Z"),
    "cards": (list_of(is_object), "a list of objects"),
    "models": (
        lambda value: list_of(is_object)(value) and value,
        "a non-empty list of objects",
    ),
}
CARD = {
    "id": ID,
    "familyGroup": TEXT,
    "displayName": TEXT,
    "description": TEXT,
    "transcription": TRANSCRIPTION,
    "recognitionLanguages": TEXT,
}
MODEL = {
    **CARD,
    "cardId": ID,
    "engine": (one_of(*ENGINE_FILES), "a shipped engine"),
    "runtimeId": TEXT,
    "version": TEXT,
    "directoryName": SAFE_NAME,
    "source": TEXT,
    "licenseAttribution": TEXT,
    "performanceClass": (
        one_of("light", "balanced", "demanding", "unmeasured"),
        "light, balanced, demanding or unmeasured",
    ),
    "languagePolicy": (is_object, "an object"),
    "runtimeConfig": (is_object, "an object"),
    "artifacts": (
        lambda value: list_of(is_object)(value) and value,
        "a non-empty list of objects",
    ),
}
MODEL_OPTIONAL = {
    "minEngineVersion": (nullable(matches(r"[0-9]+\.[0-9]+\.[0-9]+")), "null or x.y.z"),
    "requiredCapabilities": (list_of(is_text), "a list of names"),
    "variantId": (nullable(is_text), "null or non-blank text"),
    "infoUrl": (nullable(is_https), "null or an https:// URL"),
    "runtimeSummary": (nullable(is_text), "null or non-blank text"),
    "experimental": FLAG,
    "hasBuiltInCleanup": FLAG,
    "assumeEnglishForS1WhenUndetected": FLAG,
    "archive": (nullable(is_object), "null or an object"),
    "archiveRoot": (nullable(is_safe_name), "null or a flat directory name"),
    "completionMarker": SAFE_NAME,
}
ARTIFACT = {
    "name": SAFE_NAME,
    "url": (is_artifact_url, f"an https:// URL on {', '.join(ARTIFACT_HOSTS)}"),
    "sizeBytes": (lambda value: is_int(value, 1), "a positive integer"),
    "sha256": (matches(r"[0-9a-f]{64}"), "64 lowercase hexadecimal characters"),
}
POLICY = {
    "type": (
        one_of("fixed", "auto_only", "select_required", "select_or_auto"),
        "fixed, auto_only, select_required or select_or_auto",
    )
}
POLICY_OPTIONAL = {
    "code": (nullable(matches(LANGUAGE_CODE)), "a language code"),
    "codes": (nullable(CODES[0]), CODES[1]),
    "defaultCode": (nullable(is_text), "a language code"),
    "reportsDetectedLanguage": FLAG,
}


def check_fields(value, path, required, optional, errors):
    """Report missing, unknown (usually misspelled) and malformed fields."""
    for name in required:
        if name not in value:
            errors.append(f"{path}.{name}: missing")
    for name, item in value.items():
        rule = required.get(name) or optional.get(name)
        if rule is None:
            errors.append(f"{path}.{name}: unknown field")
        elif not rule[0](item):
            errors.append(f"{path}.{name}: must be {rule[1]}, got {item!r:.80}")


def check_unique(items, field, path, errors):
    seen = []
    for value in (item.get(field) for item in items):
        if value is not None and value in seen:
            errors.append(f"{path}: duplicate {field} {value!r}")
        seen.append(value)


def check_language_policy(policy, path, errors):
    check_fields(policy, path, POLICY, POLICY_OPTIONAL, errors)
    kind, codes, default = (policy.get(key) for key in ("type", "codes", "defaultCode"))
    if kind == "fixed":
        if policy.get("code") is None:
            errors.append(f"{path}.code: required when type is fixed")
        return
    if not isinstance(codes, list) or not codes:
        errors.append(f"{path}.codes: must not be empty")
        return
    if any(code in codes[:index] for index, code in enumerate(codes)):
        errors.append(f"{path}.codes: contains a duplicate")
    automatic = kind == "select_or_auto" and default == "auto"
    if default is not None and default not in codes and not automatic:
        errors.append(f"{path}.defaultCode: {default!r} is not in codes")


def check_geometry(geometry, pte_sha256, path, errors):
    """Same shape as one variant in app/src/main/assets/asr4all-geometry.json."""
    if not is_object(geometry):
        errors.append(f"{path}: must be an object")
        return
    if geometry.get("sha256") != pte_sha256:
        errors.append(f"{path}.sha256: does not match the pteFile artifact")
    methods = geometry.get("methods")
    if not is_object(methods):
        errors.append(f"{path}.methods: must be an object")
        return
    for name in GEOMETRY_METHODS:
        if name not in methods:
            errors.append(f"{path}.methods.{name}: missing")

    def is_tensor(value):
        return (
            is_object(value)
            and is_int(value.get("dtype"), 0)
            and list_of(lambda size: is_int(size, 0))(value.get("shape"))
        )

    for name, method in methods.items():
        for side in ("inputs", "outputs"):
            tensors = method.get(side) if is_object(method) else None
            if not tensors or not list_of(is_tensor)(tensors):
                errors.append(
                    f"{path}.methods.{name}.{side}: must list dtype and shape objects"
                )


def check_runtime_config(engine, config, artifacts, path, errors):
    hashes = {
        item["name"]: item.get("sha256")
        for item in artifacts
        if isinstance(item.get("name"), str)
    }

    def check(key, valid, expected):
        if not valid(config.get(key)):
            errors.append(
                f"{path}.{key}: must be {expected}, got {config.get(key)!r:.80}"
            )

    names = ENGINE_FILES[engine]
    if (
        engine in ("parakeet_redux", "phonon", "whistle")
        and config.get("modelFile") is not None
    ):
        names = ("modelFile",)
    for key in names:
        check(key, one_of(*hashes), "the name of an artifact")
    if engine == "transcribe_cpp":
        if "minSamples" in config:
            check(
                "minSamples", lambda value: is_int(value, 0), "an integer of 0 or more"
            )
        if "maxThreads" in config:
            check(
                "maxThreads",
                lambda value: is_int(value, 1, 16),
                "an integer from 1 to 16",
            )
        check(
            "chunkSeconds",
            nullable(lambda value: is_int(value, 1)),
            "null or a positive integer",
        )
    elif engine in ("sherpa_offline_transducer", "sherpa_online_transducer"):
        check(
            "featureDim",
            lambda value: is_int(value, 80) and value in (80, 128),
            "80 or 128",
        )
    elif engine == "sherpa_offline_cohere":
        check("chunkSeconds", lambda value: is_int(value, 1), "a positive integer")
    elif engine == "moonshine":
        check("arch", one_of(*MOONSHINE_ARCHS), ", ".join(MOONSHINE_ARCHS))
    elif engine == "asr4all" and config.get("geometry") is not None:
        pte = config.get("pteFile")
        expected = hashes.get(pte) if isinstance(pte, str) else None
        check_geometry(config["geometry"], expected, f"{path}.geometry", errors)


def check_model(model, path, errors):
    check_fields(model, path, MODEL, MODEL_OPTIONAL, errors)
    artifacts = model.get("artifacts")
    artifacts = (
        list(filter(is_object, artifacts)) if isinstance(artifacts, list) else []
    )
    for index, artifact in enumerate(artifacts):
        check_fields(artifact, f"{path}.artifacts[{index}]", ARTIFACT, {}, errors)
    check_unique(artifacts, "name", f"{path}.artifacts", errors)
    if is_object(model.get("archive")):
        check_fields(model["archive"], f"{path}.archive", ARTIFACT, {}, errors)
    if (model.get("archive") is None) != (model.get("archiveRoot") is None):
        errors.append(f"{path}: archive and archiveRoot must be set together")
    if is_object(model.get("languagePolicy")):
        check_language_policy(model["languagePolicy"], f"{path}.languagePolicy", errors)
    engine, config = model.get("engine"), model.get("runtimeConfig")
    if MODEL["engine"][0](engine) and is_object(config):
        check_runtime_config(engine, config, artifacts, f"{path}.runtimeConfig", errors)


def validate_catalog(data: bytes, max_bytes: int = MAX_BYTES) -> list[str]:
    """Return every problem found in the raw catalog bytes; an empty list means valid."""
    if len(data) > max_bytes:
        return [f"catalog: {len(data)} bytes is over the {max_bytes} byte limit"]
    try:
        catalog = json.loads(data.decode("utf-8"))
    except (ValueError, RecursionError) as error:
        return [f"catalog: not valid UTF-8 JSON: {error}"]
    if not is_object(catalog):
        return ["catalog: must be an object"]
    errors: list[str] = []
    check_fields(catalog, "catalog", CATALOG, {}, errors)
    cards, models = (
        list(filter(is_object, catalog[key]))
        if isinstance(catalog.get(key), list)
        else []
        for key in ("cards", "models")
    )
    for index, card in enumerate(cards):
        check_fields(card, f"cards[{index}]", CARD, {}, errors)
    check_unique(cards, "id", "cards", errors)
    card_ids = [card.get("id") for card in cards]
    for index, model in enumerate(models):
        path = f"models[{index}] ({model.get('id')!r:.70})"
        check_model(model, path, errors)
        if model.get("cardId") is not None and model["cardId"] not in card_ids:
            errors.append(f"{path}.cardId: no card has id {model['cardId']!r:.80}")
    check_unique(models, "id", "models", errors)
    check_unique(models, "directoryName", "models", errors)
    return errors


class CheckedRedirects(urllib.request.HTTPRedirectHandler):
    """Follow redirects only to hosts we trust for the original download."""

    def __init__(self, url, sha256):
        self.from_hugging_face = urlsplit(url).hostname == "huggingface.co"
        self.sha256 = sha256

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        host = urlsplit(newurl).hostname or ""
        storage = self.from_hugging_face and host.endswith(HUGGING_FACE_CDN)
        if not newurl.startswith("https://") or not (host in ARTIFACT_HOSTS or storage):
            raise ValueError(f"redirects to a host that is not allowed: {host}")
        # For LFS files Hugging Face names the SHA-256 here; other files have a shorter git hash.
        linked = headers.get("X-Linked-ETag", "").strip('"')
        if (
            self.from_hugging_face
            and ARTIFACT["sha256"][0](linked)
            and linked != self.sha256
        ):
            raise ValueError(f"Hugging Face reports SHA-256 {linked}")
        request = super().redirect_request(req, fp, code, msg, headers, newurl)
        if request is not None:
            request.method = req.get_method()  # Python before 3.13 turns HEAD into GET.
        return request


def check_url(artifact, attempts=3):
    """Return a problem with one download, or None."""
    opener = urllib.request.build_opener(
        CheckedRedirects(artifact["url"], artifact["sha256"])
    )
    # download.moonshine.ai refuses Python's default user agent.
    headers = {"Accept-Encoding": "identity", "User-Agent": "model-catalog-validator"}
    request = urllib.request.Request(artifact["url"], method="HEAD", headers=headers)
    problem = None
    for attempt in range(attempts):
        if attempt:
            time.sleep(2 * attempt)
        try:
            with opener.open(request, timeout=30) as response:
                size = response.headers.get("Content-Length")
                if response.status != 200:
                    return f"HTTP {response.status}"
                if size is not None and size != str(artifact["sizeBytes"]):
                    return f"server reports {size} bytes, catalog says {artifact['sizeBytes']}"
                return None
        except (OSError, http.client.HTTPException) as error:
            problem = str(error) or type(error).__name__
        except ValueError as error:
            return str(error)
    return problem


def check_urls(catalog: dict) -> list[str]:
    """Check what the app downloads: the archive when a model has one, else its artifacts."""
    errors = []
    downloads = {}
    for model in catalog["models"]:
        for item in [model["archive"]] if model.get("archive") else model["artifacts"]:
            # Packs can share a file; the key keeps a disagreement about its size or hash.
            downloads[item["url"], item["sizeBytes"], item["sha256"]] = (
                model["id"],
                item,
            )
    with ThreadPoolExecutor(8) as pool:
        problems = pool.map(check_url, [item for _, item in downloads.values()])
        for (model_id, item), problem in zip(downloads.values(), problems, strict=True):
            if problem:
                errors.append(f"{model_id}: {item['url']}: {problem}")
    return errors


def main(arguments=None) -> int:
    parser = argparse.ArgumentParser(description="Validate a model catalog.")
    parser.add_argument("catalog", type=Path)
    parser.add_argument(
        "--bundled-asset",
        type=Path,
        help="fail unless this file is byte-for-byte identical",
    )
    parser.add_argument(
        "--check-urls",
        action="store_true",
        help="also check every download with HTTP HEAD",
    )
    parser.add_argument("--max-bytes", type=int, default=MAX_BYTES)
    options = parser.parse_args(arguments)
    try:
        data = options.catalog.read_bytes()
        bundled = options.bundled_asset.read_bytes() if options.bundled_asset else data
    except OSError as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 1
    errors = validate_catalog(data, options.max_bytes)
    if options.check_urls and not errors:
        errors = check_urls(json.loads(data))
    if bundled != data:
        errors.append(f"{options.bundled_asset}: differs from {options.catalog}")
    for error in errors:
        print(f"ERROR: {error}", file=sys.stderr)
    if errors:
        print(f"{options.catalog}: {len(errors)} problem(s)", file=sys.stderr)
        return 1
    catalog = json.loads(data)
    print(
        f"{options.catalog}: valid. Version {catalog['catalogVersion']}, "
        f"{len(catalog['cards'])} cards, {len(catalog['models'])} models, {len(data)} bytes"
        + (", downloads checked" if options.check_urls else "")
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
