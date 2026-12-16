#!/usr/bin/env python3
"""Offline MAIP v2 / MAE v2 editorial authoring, outside the Android APK.
No network, no key generation, no automatic approval. Requires Python 3 and OpenSSL.
"""
import argparse
from datetime import date
import hashlib
import json
import math
import os
import re
import struct
import subprocess
import tempfile
from pathlib import Path

MAX = 2 * 1024 * 1024
PAYLOAD_MAX = MAX - 76
PACKAGE_MAX = MAX - 76 - 84
KEY_ID = re.compile(r"[A-Za-z0-9._:-]{1,96}\Z")
KINDS = {"INFLUENCES", "INFLUENCED_BY", "SUBGENRE_OF", "FUSION_OF", "ASSOCIATED_WITH"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_bounded(path, limit):
    with Path(path).open("rb") as stream:
        data = stream.read(limit + 1)
    require(len(data) <= limit, "input exceeds budget")
    return data


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "duplicate JSON key")
        result[key] = value
    return result


def reject_json_constant(value):
    raise ValueError("non-finite JSON constant: " + value)


def finite_json_float(value):
    number = float(value)
    require(math.isfinite(number), "non-finite JSON number: " + value)
    return number


def load_json(path):
    return json.loads(read_bounded(path, 8 * MAX).decode("utf-8"),
                      object_pairs_hook=unique_object, parse_constant=reject_json_constant,
                      parse_float=finite_json_float)


def text(value, limit, multiline=False):
    require(isinstance(value, str) and bool(value.strip()), "blank or non-text field")
    try:
        raw = value.encode("utf-16-be")
    except UnicodeEncodeError as error:
        raise ValueError("malformed UTF-16 text") from error
    require(len(raw) // 2 <= limit, "text exceeds UTF-16 limit")
    require(all(not (ord(c) < 32 or 127 <= ord(c) <= 159) or (multiline and c in "\n\t") for c in value), "control character")
    return value


def mutf(value):
    # Java DataOutputStream.writeUTF encodes UTF-16 units, not Unicode code points.
    raw = value.encode("utf-16-be")
    encoded = bytearray()
    for i in range(0, len(raw), 2):
        unit = int.from_bytes(raw[i:i + 2], "big")
        if 1 <= unit <= 127:
            encoded.append(unit)
        elif unit <= 2047:
            encoded.extend((0xc0 | (unit >> 6), 0x80 | (unit & 63)))
        else:
            encoded.extend((0xe0 | (unit >> 12), 0x80 | ((unit >> 6) & 63), 0x80 | (unit & 63)))
    require(len(encoded) <= 65535, "modified UTF length exceeded")
    return struct.pack(">H", len(encoded)) + encoded


def fields(obj, *names):
    require(isinstance(obj, dict) and set(obj) == set(names), "missing or unexpected fields: " + ", ".join(names))


def array(value, limit):
    require(isinstance(value, list) and len(value) <= limit, "invalid list size")
    return value


DNS_LABEL = re.compile(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\Z")
URL_TAIL = re.compile(r"(?:[A-Za-z0-9._~!$&'()*+,;=:@/?-]|%[0-9A-Fa-f]{2})*\Z")


def canonical_id(value):
    value = text(value, 96)
    require(value == value.strip(), "padded canonical identity")
    return value


def safe_url(url):
    if not isinstance(url, str) or not 9 <= len(url) <= 2048 or not url.startswith("https://"):
        return False
    rest = url[8:]
    match = re.search(r"[/?]", rest)
    boundary = match.start() if match else len(rest)
    host, tail = rest[:boundary], rest[boundary:]
    labels = host.split(".")
    return (len(host) <= 253 and len(labels) >= 2 and all(DNS_LABEL.fullmatch(label) for label in labels)
            and bool(re.match(r"[A-Za-z]", labels[-1])) and bool(URL_TAIL.fullmatch(tail)))


def source(obj):
    fields(obj, "title", "url")
    title, url = text(obj["title"], 200), text(obj["url"], 2048)
    require(safe_url(url), "invalid HTTPS source")
    return mutf(title) + mutf(url)

def encode(corpus, registry, seed_ids):
    fields(corpus, "revision", "records")
    rev = corpus["revision"]
    require(type(rev) is int and 0 <= rev < 2**63, "invalid revision")
    records = array(corpus["records"], 1024)
    require(rev != 0 or not records, "revision zero must be the empty base")
    ids, approvals = set(), set()
    body = bytearray(struct.pack(">IIqI", 0x4D414531, 2, rev, len(records)))

    def review(obj):
        fields(obj, "approvalId", "licenseRef")
        approval = text(obj["approvalId"], 96)
        require(KEY_ID.fullmatch(approval) and approval not in approvals, "invalid or duplicate approval")
        approvals.add(approval)
        return mutf(approval) + mutf(text(obj["licenseRef"], 160))

    for record in records:
        fields(record, "genreId", "revision", "overview", "source", "reviews", "milestones", "scenes", "relations")
        canonical_id(record["genreId"])
    for record in sorted(records, key=lambda x: x["genreId"].encode("utf-16-be")):
        gid = record["genreId"]
        require(gid in registry and gid not in seed_ids and gid not in ids, "unknown, seed or duplicate genre")
        ids.add(gid)
        ms, scenes, edges = (array(record[k], n) for k, n in [("milestones", 6), ("scenes", 6), ("relations", 12)])
        reviews = array(record["reviews"], 25)
        require(len(reviews) == 1 + len(ms) + len(scenes) + len(edges), "one review per fact required")
        body.extend(mutf(gid) + mutf(text(record["revision"], 128, True)) + mutf(text(record["overview"], 2400, True)) + source(record["source"]) + review(reviews[0]))
        body.extend(struct.pack(">I", len(ms)))
        for i, item in enumerate(ms):
            fields(item, "period", "title", "description", "source")
            body.extend(mutf(text(item["period"], 128, True)) + mutf(text(item["title"], 240, True)) + mutf(text(item["description"], 1200, True)) + source(item["source"]) + review(reviews[i + 1]))
        body.extend(struct.pack(">I", len(scenes)))
        for item in scenes:
            fields(item, "place", "period", "context", "source")
            body.extend(mutf(text(item["place"], 240, True)) + mutf(text(item["period"], 128, True)) + mutf(text(item["context"], 1200, True)) + source(item["source"]))
        body.extend(struct.pack(">I", len(edges)))
        seen = set()
        for edge in edges:
            fields(edge, "toGenreId", "kind", "targetDisplayName", "explanation", "sources")
            target, kind = canonical_id(edge["toGenreId"]), edge["kind"]
            require(target in registry and target != gid and kind in KINDS and (target, kind) not in seen, "invalid relation")
            seen.add((target, kind))
            sources = array(edge["sources"], 3)
            require(sources, "relation requires sources")
            body.extend(mutf(target) + mutf(kind) + mutf(text(edge["targetDisplayName"], 240, True)) + mutf(text(edge["explanation"], 1200, True)) + struct.pack(">I", len(sources)))
            for s in sources:
                body.extend(source(s))
        for approval in reviews[1 + len(ms):]:
            body.extend(review(approval))
        require(len(body) + 32 <= PAYLOAD_MAX, "corpus exceeds permanent budget")
    return bytes(body) + hashlib.sha256(body).digest()


def load_predecessor(base_json, base_mae, expected_base_sha256, registry, seed_ids):
    """Recover exact historic canonical MAE v2 bytes without reinterpreting facts.

    This is only a CAS input. The device independently checks the installed
    receipt, revision, canonical structure and digest; it never grants trust
    to this file. The successor always passes the current encode() rules.
    """
    require((base_json is None) != (base_mae is None), "choose exactly one base input")
    if base_json is not None:
        require(expected_base_sha256 is None, "base digest pin is only for raw MAE recovery")
        base = load_json(base_json)
        return base["revision"], encode(base, registry, seed_ids)
    require(expected_base_sha256 is not None, "raw MAE recovery requires independent digest pin")
    raw = read_bounded(base_mae, PAYLOAD_MAX)
    require(len(raw) >= 52 and sha(raw) == digest_text(expected_base_sha256), "raw predecessor digest mismatch")
    require(hashlib.sha256(raw[:-32]).digest() == raw[-32:], "raw predecessor checksum mismatch")
    magic, schema, revision, count = struct.unpack_from(">IIqI", raw)
    require(magic == 0x4D414531 and schema == 2 and 0 < revision < 2**63 - 1 and count <= 1024,
            "raw predecessor must be a non-bootstrap MAE v2")
    require((count == 0 and len(raw) == 52) or (count > 0 and len(raw) > 52), "invalid predecessor length")
    return revision, raw


def require_envelope_budget(payload, key_id):
    require(isinstance(key_id, str) and KEY_ID.fullmatch(key_id), "invalid signer ID")
    # Header + exact ASCII signer MUTF + three digests + payload length +
    # payload + signature length + largest allowed RSA signature.
    require(8 + len(mutf(key_id)) + 96 + 4 + len(payload) + 4 + 512 <= PACKAGE_MAX,
            "envelope exceeds budget for maximum RSA signature")


def registry_from(path):
    registry = load_json(path)
    fields(registry, "format", "taxonomyRevision", "genreIds", "seedIds", "sha256")
    require(registry["format"] == "MARG-v1", "versioned canonical registry required")
    revision = registry["taxonomyRevision"]
    require(isinstance(revision, str) and re.fullmatch(r"[A-Za-z0-9._:-]{1,128}", revision), "invalid taxonomy revision")
    ids = array(registry["genreIds"], 1024)
    seeds = array(registry["seedIds"], 1024)
    for value in ids + seeds:
        canonical_id(value)
    require(ids and len(set(ids)) == len(ids) and len(set(seeds)) == len(seeds) and seeds and set(seeds) <= set(ids), "invalid registry export")
    # Match Kotlin MARG digest: JVM lexical order, modified UTF, big endian.
    def ordered(values):
        return struct.pack(">I", len(values)) + b"".join(mutf(v) for v in sorted(values, key=lambda x: x.encode("utf-16-be")))
    digest = hashlib.sha256(struct.pack(">II", 0x4D415247, 1) + mutf(revision) + ordered(ids) + ordered(seeds)).hexdigest()
    require(registry["sha256"] == digest, "registry digest mismatch")
    # A digest is NOT a source attestation. Operator obtains this export from
    # the trusted integrator; never accept an export supplied by the MAIP itself.
    return set(ids), set(seeds), digest


def pinned_registry(path, expected_sha):
    """Use the same independently pinned current MARG at every release step."""
    expected = digest_text(expected_sha)
    registry = registry_from(path)
    require(registry[2] == expected, "MARG differs from independently expected pin")
    return registry


def predecessor_registry(path, expected_sha, current):
    """An explicit historical registry needs an independent canonical MARG pin.

    This is not provenance attestation; the operator supplies the independently
    recorded digest. No historical registry is needed for an unchanged base.
    """
    require((path is None) == (expected_sha is None),
            "historical MARG and independent pin must be supplied together")
    if path is None:
        return current
    return pinned_registry(path, expected_sha)


def canonical_json(obj):
    # Stable desktop audit representation, not an Android wire format.
    return json.dumps(obj, ensure_ascii=True, sort_keys=True, separators=(",", ":"), allow_nan=False).encode("ascii")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def digest_text(value):
    require(isinstance(value, str) and re.fullmatch(r"[0-9a-f]{64}", value) and value != "0" * 64, "invalid SHA-256")
    return value


def pinned_public_key(path, expected_sha):
    """One bounded public-key snapshot for pinning, inspection and verification."""
    expected = digest_text(expected_sha)
    pem = read_bounded(path, 8192)
    require(pem.startswith(b"-----BEGIN PUBLIC KEY-----") and
            pem.rstrip().endswith(b"-----END PUBLIC KEY-----") and
            pem.count(b"-----BEGIN ") == 1 and pem.count(b"-----END ") == 1 and
            b"PRIVATE KEY" not in pem, "only one public SPKI PEM permitted")
    der = subprocess.run(["openssl", "pkey", "-pubin", "-outform", "DER"], input=pem,
                         stdout=subprocess.PIPE, check=True).stdout
    require(0 < len(der) <= 1024 and sha(der) == expected, "SPKI pin mismatch")
    details = subprocess.run(["openssl", "rsa", "-pubin", "-inform", "DER", "-text", "-noout"],
                             input=der, stdout=subprocess.PIPE, check=True).stdout.decode("ascii")
    match = re.search(r"Public-Key: \((\d+) bit\)", details)
    require(match and 2048 <= int(match.group(1)) <= 4096, "RSA modulus outside policy")
    return der, int(match.group(1))


def review_inventory(corpus):
    # encode() validates count, structure and unique approval IDs before this call.
    result = []
    for record in corpus["records"]:
        facts = [("overview", {"overview": record["overview"], "source": record["source"]}, [record["source"]])]
        for kind, entries in (("milestone", record["milestones"]), ("scene", record["scenes"]), ("relation", record["relations"])):
            for fact in entries:
                facts.append((kind, fact, fact["sources"] if kind == "relation" else [fact["source"]]))
        for (kind, fact, sources), review in zip(facts, record["reviews"]):
            bound = {"genreId": record["genreId"], "recordRevision": record["revision"], "kind": kind, "fact": fact, "review": review}
            result.append({"approvalId": review["approvalId"], "licenseRef": review["licenseRef"],
                           "genreId": record["genreId"], "kind": kind, "factSha256": sha(canonical_json(bound)),
                           "sources": sources})
    return sorted(result, key=lambda x: x["approvalId"])


def draft_dossier(binding, corpus):
    return {"format": "MAIP-REVIEW-v1", "binding": binding, "status": "pending",
            "releaseReviewer": "", "releaseReviewedOn": "", "releaseRationale": "",
            "facts": [{**fact, "status": "pending", "reviewer": "", "reviewedOn": "", "rationale": "",
                       "rights": [{"source": source, "decision": "pending", "attribution": "", "basis": ""}
                                  for source in fact["sources"]]} for fact in review_inventory(corpus)]}


def reviewed_date(value):
    require(isinstance(value, str) and re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", value), "review date required")
    date.fromisoformat(value)


def validate_dossier(dossier, binding, corpus):
    fields(dossier, "format", "binding", "status", "releaseReviewer", "releaseReviewedOn", "releaseRationale", "facts")
    require(dossier["format"] == "MAIP-REVIEW-v1" and canonical_json(dossier["binding"]) == canonical_json(binding) and dossier["status"] == "approved", "release dossier is not approved for these inputs")
    text(dossier["releaseReviewer"], 160); reviewed_date(dossier["releaseReviewedOn"]); text(dossier["releaseRationale"], 2400, True)
    expected = review_inventory(corpus)
    entries = array(dossier["facts"], 1024 * 25)
    require(len(entries) == len(expected), "one review per fact required")
    for entry, fact in zip(entries, expected):
        fields(entry, *fact.keys(), "status", "reviewer", "reviewedOn", "rationale", "rights")
        require(all(entry[k] == v for k, v in fact.items()) and entry["status"] == "approved", "fact review missing, changed or not approved")
        text(entry["reviewer"], 160); reviewed_date(entry["reviewedOn"]); text(entry["rationale"], 2400, True)
        rights = array(entry["rights"], 3)
        require(len(rights) == len(fact["sources"]), "one rights decision per source required")
        for right, source in zip(rights, fact["sources"]):
            fields(right, "source", "decision", "attribution", "basis")
            require(right["source"] == source and right["decision"] in {"original-paraphrase", "licensed-reuse", "public-domain"}, "source rights unresolved")
            text(right["attribution"], 512, True); text(right["basis"], 2400, True)
    # This verifies completeness and identity, never the truth or legality of a declaration.
    return sha(canonical_json(dossier))


def write_new(path, data):
    """Publish complete bytes without replacing an existing directory entry.

    The operator's output filesystem must support hard links. Stage on the
    same filesystem; do not fall back to a partial direct write. This is a
    per-file publication guarantee, not a multi-file or power-loss transaction.
    """
    target = Path(path).absolute()
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode="wb", dir=target.parent,
                                         prefix=".atlas-output-", delete=False) as stream:
            temporary = Path(stream.name)
            require(stream.write(data) == len(data), "incomplete output write")
            stream.flush()
            os.fsync(stream.fileno())
        # Atomic no-replace publication on supported local filesystems. In
        # particular, do not follow a dangling destination symlink.
        os.link(temporary, target)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    build = sub.add_parser("build", help="produce unsigned canonical corpus")
    for name in ("registry", "corpus", "output"):
        build.add_argument("--" + name, required=True)
    draft = sub.add_parser("draft-review", help="write a pending review dossier for exact candidate inputs")
    prepare = sub.add_parser("prepare", help="print exact unsigned envelope digest for review")
    sign = sub.add_parser("sign", help="sign reviewed payload, using operator-controlled key")
    for command in (draft, prepare, sign):
        for name in ("registry", "next", "key-id", "spki-sha256"):
            command.add_argument("--" + name, required=True)
        bases = command.add_mutually_exclusive_group(required=True)
        bases.add_argument("--base", help="previous corpus JSON")
        bases.add_argument("--base-mae", help="exact historical MAE v2 payload, recovery only")
        command.add_argument("--expected-base-sha256", help="independently recorded SHA-256 of raw predecessor")
        command.add_argument("--base-registry", help="previous verified MARG export, only to reconstruct the exact old base")
        command.add_argument("--expected-base-registry-sha256", help="independent canonical MARG digest; required with --base-registry")
    # Sign already has an independent approved registry pin; require the
    # equivalent input before building or preparing any other candidate.
    for command in (build, draft, prepare):
        command.add_argument("--expected-registry-sha256", required=True)
    draft.add_argument("--output", required=True)
    for command in (prepare, sign):
        command.add_argument("--dossier", required=True)
    for name in ("private-key", "public-key", "approved-sha256", "approved-registry-sha256", "output"):
        sign.add_argument("--" + name, required=True)
    args = parser.parse_args()
    expected_registry = (args.approved_registry_sha256 if args.action == "sign"
                         else args.expected_registry_sha256)
    registry, seeds, registry_sha = pinned_registry(args.registry, expected_registry)
    if args.action == "build":
        data = encode(load_json(args.corpus), registry, seeds)
        write_new(args.output, data)
        print(hashlib.sha256(data).hexdigest())
        return
    nxt = load_json(args.next)
    # Retired identities may exist in the installed base. Reconstruct old
    # bytes with the old registry; ALWAYS admit the successor against current.
    require(args.base_mae is None or args.base_registry is not None, "raw MAE recovery requires explicit historical MARG")
    old_registry, old_seeds, old_sha = predecessor_registry(
        args.base_registry, args.expected_base_registry_sha256, (registry, seeds, registry_sha))
    base_revision, base_bytes = load_predecessor(args.base, args.base_mae, args.expected_base_sha256, old_registry, old_seeds)
    payload = encode(nxt, registry, seeds)
    require(nxt["revision"] == base_revision + 1, "revision must increase by exactly one")
    require_envelope_budget(payload, args.key_id)
    binding = {"baseRevision": base_revision, "nextRevision": nxt["revision"], "signerId": args.key_id,
               "spkiSha256": digest_text(args.spki_sha256), "baseSha256": sha(base_bytes),
               "baseRegistrySha256": old_sha, "registrySha256": registry_sha, "payloadSha256": sha(payload)}
    if args.action == "draft-review":
        write_new(args.output, canonical_json(draft_dossier(binding, nxt)) + b"\n")
        return
    dossier_sha = validate_dossier(load_json(args.dossier), binding, nxt)
    body = (struct.pack(">II", 0x4D414950, 2) + mutf(args.key_id) + hashlib.sha256(base_bytes).digest()
            + bytes.fromhex(registry_sha) + bytes.fromhex(dossier_sha) + struct.pack(">I", len(payload)) + payload)
    # Approval is bound to the exact envelope (base, signer and payload), not just text.
    digest = hashlib.sha256(body).hexdigest()
    if args.action == "prepare":
        print(json.dumps({"baseRevision": base_revision, "nextRevision": nxt["revision"],
                          "signerId": args.key_id, "unsignedSha256": digest,
                          "registrySha256": registry_sha, "baseRegistrySha256": old_sha,
                          "payloadSha256": hashlib.sha256(payload).hexdigest(), "dossierSha256": dossier_sha,
                          "spkiSha256": args.spki_sha256}, sort_keys=True))
        return
    require(digest == args.approved_sha256, "unsigned envelope not approved; SHA-256=" + digest)
    der, bits = pinned_public_key(args.public_key, args.spki_sha256)
    with tempfile.TemporaryDirectory(prefix="maip-") as temp:
        message, signature = Path(temp) / "body.bin", Path(temp) / "sig.bin"
        message.write_bytes(body)
        public_snapshot = Path(temp) / "pinned-spki.der"
        public_snapshot.write_bytes(der)
        subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(Path(args.private_key).resolve()), "-sigopt", "rsa_padding_mode:pkcs1", "-out", str(signature), str(message)], check=True)
        sig = read_bounded(signature, 512)
        require(len(sig) == (bits + 7) // 8, "RSA signature size differs from pinned modulus")
        subprocess.run(["openssl", "dgst", "-sha256", "-keyform", "DER", "-verify", str(public_snapshot), "-sigopt", "rsa_padding_mode:pkcs1", "-signature", str(signature), str(message)], check=True)
    package = body + struct.pack(">I", len(sig)) + sig
    require(len(package) <= PACKAGE_MAX, "package exceeds permanent budget")
    write_new(args.output, package)
    print(hashlib.sha256(package).hexdigest())


if __name__ == "__main__":
    main()
