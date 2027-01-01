"""Draft a model catalog entry from pinned Hugging Face metadata. Nothing is downloaded.

python3 tools/import_catalog_model.py --source handy-models --model-id parakeet-ultra --quant Q4_K_M
python3 tools/import_catalog_model.py --source tinyasr --variant fr-de --languages fr,de \
    --insert-into catalog/v1/models.json

Review the wording, the licence and the language policy before publishing. An update of a model
that is already in the catalog keeps its reviewed text and settings.
"""

import argparse
import json
import re
import sys
import urllib.parse
import urllib.request
from datetime import UTC, datetime
from pathlib import Path

import validate_model_catalog

HANDY_CATALOG = "https://raw.githubusercontent.com/handy-computer/models/main/packages/models/catalog.json"
TINYASR_REPOSITORY = "TelegramMessenger/TinyASR"
TINYASR_VAD = "silero_vad.onnx.gz"
QUANTS = {"Q4_K_M": ("q4", "4-bit"), "Q8_0": ("q8", "8-bit")}
UNTESTED = "This experimental model has not been tested on a phone."
LANGUAGE_NAMES = {
    "af": "Afrikaans",
    "am": "Amharic",
    "ar": "Arabic",
    "as": "Assamese",
    "az": "Azerbaijani",
    "ba": "Bashkir",
    "be": "Belarusian",
    "bg": "Bulgarian",
    "bn": "Bangla",
    "bs": "Bosnian",
    "cs": "Czech",
    "da": "Danish",
    "de": "German",
    "el": "Greek",
    "en": "English",
    "es": "Spanish",
    "et": "Estonian",
    "fa": "Persian",
    "fi": "Finnish",
    "fr": "French",
    "gu": "Gujarati",
    "he": "Hebrew",
    "hi": "Hindi",
    "hr": "Croatian",
    "hu": "Hungarian",
    "hy": "Armenian",
    "id": "Indonesian",
    "is": "Icelandic",
    "it": "Italian",
    "ja": "Japanese",
    "ka": "Georgian",
    "kk": "Kazakh",
    "km": "Khmer",
    "kn": "Kannada",
    "ko": "Korean",
    "ku": "Kurdish",
    "ky": "Kyrgyz",
    "lo": "Lao",
    "lt": "Lithuanian",
    "lv": "Latvian",
    "mk": "Macedonian",
    "ml": "Malayalam",
    "mn": "Mongolian",
    "mr": "Marathi",
    "ms": "Malay",
    "my": "Burmese",
    "nl": "Dutch",
    "no": "Norwegian",
    "or": "Odia",
    "pa": "Punjabi",
    "pl": "Polish",
    "pt": "Portuguese",
    "ro": "Romanian",
    "ru": "Russian",
    "si": "Sinhala",
    "sk": "Slovak",
    "sl": "Slovenian",
    "sq": "Albanian",
    "sr": "Serbian",
    "sv": "Swedish",
    "ta": "Tamil",
    "te": "Telugu",
    "tg": "Tajik",
    "th": "Thai",
    "tk": "Turkmen",
    "tr": "Turkish",
    "tt": "Tatar",
    "uk": "Ukrainian",
    "ur": "Urdu",
    "uz": "Uzbek",
    "vi": "Vietnamese",
    "yue": "Cantonese",
    "zh": "Chinese",
}


class ImportFailure(Exception):
    """The source cannot give a safe entry."""


def note(message):
    print(f"NOTE: {message}", file=sys.stderr)


def fetch_json(url):
    if not url.startswith("https://"):
        raise ImportFailure(f"Only https:// sources are supported: {url}")
    with urllib.request.urlopen(url, timeout=30) as response:
        return json.load(response)


def language_list(codes):
    bases = list(dict.fromkeys(code.split("-")[0] for code in codes))
    if len(bases) > 6:
        return f"{len(bases)} languages"
    names = [LANGUAGE_NAMES.get(code, code) for code in bases]
    return " and ".join(filter(None, [", ".join(names[:-1]), names[-1]]))


def artifact(repository, revision, path, size, sha256):
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ImportFailure(
            f"{repository} is not pinned to a full commit: {revision!r}"
        )
    return {
        "name": path.rsplit("/", 1)[-1],
        "url": f"https://huggingface.co/{repository}/resolve/{revision}/"
        f"{urllib.parse.quote(path)}?download=true",
        "sizeBytes": size,
        "sha256": sha256,
    }


def entry(**fields):
    """Fill the fields that every imported model shares."""
    return {
        **fields,
        "experimental": True,
        "performanceClass": "unmeasured",
        "hasBuiltInCleanup": False,
        "assumeEnglishForS1WhenUndetected": False,
        "archive": None,
        "archiveRoot": None,
    }


def handy_model(source, model_id, quant, license_text=None):
    model = next((item for item in source["models"] if item["id"] == model_id), None)
    if model is None:
        raise ImportFailure(f"No model {model_id!r} in the handy-computer catalog")
    if model["role"] != "asr":
        raise ImportFailure(
            f"{model_id} does not transcribe speech (role {model['role']})"
        )
    if quant not in model["files"]:
        raise ImportFailure(
            f"{model_id} has no {quant} file, only {', '.join(model['files'])}"
        )
    codes = model["languages"]
    if not codes:
        raise ImportFailure(f"{model_id} lists no languages")
    license_text = license_text or model["license"]
    if license_text == "other":
        raise ImportFailure(
            f"{model_id} has a custom licence. Read https://huggingface.co/{model['repository']} "
            "and pass its name with --license"
        )

    chunk_seconds = None
    if model.get("longFormStrategy") != "chunked-unbounded":
        if model.get("maxAudioSeconds"):
            chunk_seconds = int(model["maxAudioSeconds"])
        else:
            note(
                f"{model_id} gives no audio limit; check whether it needs chunkSeconds"
            )

    # Language detection does not promise that the runtime reports the language it heard.
    if len(codes) == 1:
        policy = {"type": "fixed", "code": codes[0]}
        choice = ""
    elif model["capabilities"]["languageDetection"]:
        policy = {"type": "select_or_auto", "codes": codes, "defaultCode": "auto"}
        choice = "Choose a language or let the model detect it. "
    else:
        default = "en" if "en" in codes else codes[0]
        policy = {"type": "select_required", "codes": codes, "defaultCode": default}
        choice = "Choose one language before recording. "

    file = model["files"][quant]
    weights = artifact(
        model["repository"],
        model["revision"],
        file["filename"],
        file["size"],
        file["sha256"],
    )
    slug = re.sub(r"[^a-z0-9._-]", "-", model_id.lower())
    variant, bits = QUANTS[quant]
    languages = language_list(codes)
    streaming = model["capabilities"]["streaming"] and chunk_seconds is None
    if model["capabilities"]["streaming"] and chunk_seconds is not None:
        note(
            f"{model_id} can stream, but transcribe_cpp live streams ignore audio past "
            f"{chunk_seconds}s; keeping final_only so long recordings are chunked"
        )
    behavior = (
        f"Shows text in {languages} as you speak. "
        if streaming
        else f"Turns speech in {languages} into text after you stop recording. "
    )
    return entry(
        id=f"{slug}-{variant}",
        cardId=slug,
        familyGroup=model["name"].split()[0],
        engine="transcribe_cpp",
        minEngineVersion=model.get("minEngine"),
        requiredCapabilities=["streaming"] if streaming else [],
        runtimeId="transcribe_cpp",
        variantId=variant,
        version=model["revision"],
        directoryName=f"{slug}-{variant}",
        displayName=model["name"],
        description=f"{behavior}{choice}{UNTESTED}",
        transcription="live" if streaming else "final_only",
        source=f"{model['name']}, converted to GGUF by handy-computer",
        licenseAttribution=f"{license_text}; transcribe.cpp runtime MIT",
        infoUrl=f"https://huggingface.co/{model['repository']}",
        runtimeSummary=f"transcribe.cpp, {bits} GGUF, ARM64 CPU",
        recognitionLanguages=languages,
        languagePolicy={**policy, "reportsDetectedLanguage": False},
        runtimeConfig={
            "modelFile": weights["name"],
            "minSamples": 320,
            "chunkSeconds": chunk_seconds,
            "maxThreads": 4,
        },
        artifacts=[weights],
    )


def tinyasr_model(listing, variant, codes):
    if sorted(codes) != sorted(variant.split("-")):
        note(f"--languages {','.join(codes)} differs from the pack name {variant}")
    files = {item["rfilename"]: item for item in listing["siblings"]}

    def pinned(name):
        lfs = files.get(f"models/{name}", {}).get("lfs")
        if not lfs:
            raise ImportFailure(
                f"{TINYASR_REPOSITORY} has no models/{name} with a SHA-256"
            )
        return artifact(
            TINYASR_REPOSITORY,
            listing["sha"],
            f"models/{name}",
            lfs["size"],
            lfs["sha256"],
        )

    weights, vad = pinned(f"{variant}.tzf.gz"), pinned(TINYASR_VAD)
    languages = language_list(codes)
    if len(codes) == 1:
        policy = {"type": "fixed", "code": codes[0]}
        choice = "Other languages are in separate TinyASR downloads. "
    else:
        policy = {"type": "select_required", "codes": codes, "defaultCode": codes[0]}
        choice = "Choose one of these languages before recording. "
    return entry(
        id=f"tinyasr-{variant}",
        cardId="tinyasr",
        familyGroup="TinyASR",
        engine="tinyasr",
        minEngineVersion=None,
        requiredCapabilities=["streaming"],
        runtimeId="tinyasr",
        variantId=variant,
        version=listing["sha"],
        directoryName=f"tinyasr-{variant}",
        displayName=f"TinyASR {languages}",
        description=f"Shows {languages} text as you speak. {choice}"
        f"Among the smallest models here, it needs little storage. {UNTESTED}",
        transcription="live",
        source="TinyASR by Telegram Messenger",
        licenseAttribution="Apache 2.0, trained mainly on YODAS (CC BY 3.0); Silero VAD MIT",
        infoUrl=f"https://huggingface.co/{TINYASR_REPOSITORY}",
        runtimeSummary="TinyASR, ARM64 CPU",
        recognitionLanguages=languages,
        languagePolicy={**policy, "reportsDetectedLanguage": False},
        runtimeConfig={"modelFile": weights["name"], "vadFile": vad["name"]},
        artifacts=[weights, vad],
    )


def card_for(model):
    """A first card for a new family; the maintainer reviews its text."""
    card = {key: model[key] for key in validate_model_catalog.CARD}
    return {**card, "id": model["cardId"]}


def insert_model(catalog, model, now):
    """Return a new catalog with the model added or updated, or None when nothing changed."""
    models, cards = list(catalog["models"]), list(catalog["cards"])
    index = next(
        (i for i, item in enumerate(models) if item["id"] == model["id"]), None
    )
    if index is None:
        models.append(model)
    else:
        old = models[index]
        # Files and their limits come from the source; reviewed text and choices stay.
        config = {**model["runtimeConfig"], **old["runtimeConfig"]}
        for key in ("modelFile", "vadFile"):
            if key in model["runtimeConfig"]:
                config[key] = model["runtimeConfig"][key]
        pinned = {key: model[key] for key in ("version", "artifacts")}
        if model["minEngineVersion"]:
            pinned["minEngineVersion"] = model["minEngineVersion"]
        updated = {**old, **pinned, "runtimeConfig": config}
        if (updated["version"], updated["artifacts"]) == (
            old["version"],
            old["artifacts"],
        ):
            return None
        model = models[index] = updated
    if model["cardId"] not in [card["id"] for card in cards]:
        cards.append(card_for(model))
    return {
        **catalog,
        "catalogVersion": max(
            catalog["catalogVersion"] + 1, int(now.strftime("%Y%m%d01"))
        ),
        "publishedAt": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "cards": cards,
        "models": models,
    }


def to_json(value) -> bytes:
    return (json.dumps(value, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def require_valid(data):
    errors = validate_model_catalog.validate_catalog(data)
    if errors:
        raise ImportFailure(
            "The result is not a valid catalog:\n  " + "\n  ".join(errors)
        )


def run(options):
    if options.source == "handy-models":
        model = handy_model(
            fetch_json(options.catalog_url),
            options.model_id,
            options.quant,
            options.license,
        )
    else:
        revision = f"/revision/{options.revision}" if options.revision else ""
        listing = fetch_json(
            f"https://huggingface.co/api/models/{TINYASR_REPOSITORY}{revision}?blobs=true"
        )
        model = tinyasr_model(listing, options.variant, options.languages.split(","))

    now = datetime.now(UTC)
    empty = {"schemaVersion": 1, "catalogVersion": 1, "cards": [], "models": []}
    require_valid(to_json(insert_model(empty, model, now)))
    if options.out_entry:
        options.out_entry.write_bytes(to_json(model))
    if options.insert_into:
        current = options.insert_into.read_bytes()
        require_valid(current)
        updated = insert_model(json.loads(current), model, now)
        if updated is None:
            print(f"{model['id']} is already up to date in {options.insert_into}")
            return
        require_valid(to_json(updated))
        options.insert_into.write_bytes(to_json(updated))
        if len(updated["cards"]) > len(json.loads(current)["cards"]):
            note(f"added card {updated['cards'][-1]['id']!r}; review its text")
        print(
            f"{options.insert_into}: {model['id']}, version {updated['catalogVersion']}"
        )
    elif not options.out_entry:
        sys.stdout.buffer.write(to_json(model))


def main(arguments=None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("--source", required=True, choices=("handy-models", "tinyasr"))
    handy = parser.add_argument_group("handy-models")
    handy.add_argument("--model-id", help="id in the handy-computer catalog")
    handy.add_argument("--quant", choices=QUANTS, default="Q4_K_M")
    handy.add_argument("--catalog-url", default=HANDY_CATALOG)
    handy.add_argument(
        "--license", help="licence name, needed when the source says 'other'"
    )
    tinyasr = parser.add_argument_group("tinyasr")
    tinyasr.add_argument("--variant", help="pack name, for example en-es-it-pt")
    tinyasr.add_argument(
        "--languages", help="comma-separated codes; the first is the default"
    )
    tinyasr.add_argument("--revision", help="Hugging Face commit (default: the latest)")
    parser.add_argument(
        "--out-entry", type=Path, help="write the entry here, not to stdout"
    )
    parser.add_argument(
        "--insert-into",
        type=Path,
        help="add or update the model in this catalog, if valid",
    )
    options = parser.parse_args(arguments)
    if options.source == "handy-models" and not options.model_id:
        parser.error("--source handy-models needs --model-id")
    if options.source == "tinyasr" and not (options.variant and options.languages):
        parser.error("--source tinyasr needs --variant and --languages")
    try:
        run(options)
    except (ImportFailure, OSError, ValueError) as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 1
    except (KeyError, TypeError) as error:
        print(f"ERROR: the source has an unexpected shape: {error!r}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
