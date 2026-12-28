import json
import sys
from collections import Counter, defaultdict
from pathlib import Path

def require(condition, label):
    if not condition:
        raise SystemExit("FALLO · " + label)

def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, "clave JSON repetida " + key)
        result[key] = value
    return result

require(len(sys.argv) == 2, "indica el JSON de observaciones")
data = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"),
                  object_pairs_hook=unique_object)
def names(start, end):
    return [f"C{i:02d}" for i in range(start, end + 1)]

credits = ["a-ha", "A-ha"] + names(1, 42)
units = ["A"] + names(1, 32)
def expect_keys(item, keys, label):
    require(type(item) is dict, label + " debe ser objeto")
    missing = sorted(set(keys.split()) - set(item))
    require(not missing, label + " sin " + ", ".join(missing))

expect_keys(data, "before after assignment exceptions approval_count page_clicks "
            "profile_jobs first after_retry retry_fields retry_research retry_transfers "
            "initial_process reopened source_keys", "informe")
for stage in ("before", "after"):
    expect_keys(data[stage], "tracks albums credits playlist track_credit track_album files", stage)
expect_keys(data["reopened"], "process network_attempts fields unit_tracks content_keys", "reapertura")

before, after = data["before"], data["after"]

def strings(value, label):
    require(type(value) is list and all(type(x) is str and x.strip() for x in value), label)
    return value

for key in ("approval_count", "page_clicks"):
    require(type(data[key]) is int and data[key] >= 0, key + " debe ser entero")
for snapshot in (before, after):
    for key in ("tracks", "albums", "credits", "playlist"):
        strings(snapshot[key], key)
    for key in ("track_credit", "track_album", "files"):
        relation = snapshot[key]
        require(type(relation) is dict and set(relation) == set(snapshot["tracks"]),
                key + " no cubre todas las pistas")
        require(all(type(v) is str and v.strip() for v in relation.values()), key)
    require(set(snapshot["track_album"].values()) == set(snapshot["albums"]),
            "álbumes no cubiertos")
for key in ("profile_jobs", "retry_research", "retry_fields", "retry_transfers"):
    strings(data[key], key)
for key, count in (("tracks", 70), ("albums", 62), ("credits", 44)):
    require(len(before[key]) == len(set(before[key])) == count, key)
    require(Counter(before[key]) == Counter(after[key]), key + " cambiaron")
require(Counter(before["credits"]) == Counter(credits), "créditos")
require(set(before["track_credit"]) == set(before["tracks"]), "créditos por pista")
distribution = {"a-ha": 3, "A-ha": 1}
distribution.update({k: 3 for k in names(1, 7)})
distribution.update({k: 2 for k in names(8, 17)})
distribution.update({k: 1 for k in names(18, 42)})
require(Counter(before["track_credit"].values()) == Counter(distribution),
        "distribución de créditos")
require(set(before["files"]) == set(before["tracks"]), "huellas incompletas")
require(all(before["files"].values()), "huellas vacías")
require(len(before["playlist"]) > len(set(before["playlist"])),
        "faltan repeticiones en la lista de prueba")
require(set(before["playlist"]) <= set(before["tracks"]), "playlist inválida")
for key in ("playlist", "track_credit", "track_album", "files"):
    require(before[key] == after[key], key + " cambió")

assignment = {"a-ha": "A", "A-ha": "A"}
assignment.update({k: k for k in names(1, 32)})
require(data["assignment"] == assignment, "asociaciones efectivas")
album_tracks = defaultdict(Counter)
expected_tracks = defaultdict(list)
covered_albums = set()
for tid, credit in before["track_credit"].items():
    album = before["track_album"][tid]
    album_tracks[credit][album] += 1
    if credit in assignment:
        expected_tracks[assignment[credit]].append(tid)
        covered_albums.add(album)
require(sum(map(len, expected_tracks.values())) == 60 and len(covered_albums) == 52,
        "cobertura de pistas y álbumes con identidad")
for credit in credits:
    shape = ([1, 2] if credit in ["a-ha"] + names(1, 7)
             else [1, 1] if credit in names(8, 17) else [1])
    require(sorted(album_tracks[credit].values()) == shape, "ediciones de " + credit)
exceptions = {}
for lo, hi, state in [(33, 36, "ambiguous"), (37, 38, "probable"),
                      (39, 40, "no_match"), (41, 42, "error")]:
    exceptions.update({k: state for k in names(lo, hi)})
require(data["exceptions"] == exceptions, "excepciones de investigación")
require(Counter(data["profile_jobs"]) == Counter(units), "perfiles omitidos o duplicados")
require(data["approval_count"] == 1 and data["page_clicks"] == 0,
        "interacciones adicionales")

fields = {f"{unit}/{field}": "ready" for unit in units
          for field in ("bio", "portrait", "hero")}
fields["C30/bio"] = fields["C31/hero"] = "absent"
fields["C32/hero"] = "error"
require(data["first"] == fields, "balance inicial o asignación de campo")
require(data["retry_fields"] == ["C32/hero"], "reintento no selectivo")
require(data["retry_research"] == [], "investigación innecesaria")
require(data["retry_transfers"] == ["C32/hero"], "transferencia de contenido inesperada")
fields["C32/hero"] = "ready"
require(data["after_retry"] == fields, "balance final o asignación de campo")
cold = data["reopened"]
for token in (data["initial_process"], cold["process"]):
    require(type(token) is str and token.strip(), "identificador de proceso ausente")
require(cold["process"] != data["initial_process"], "no se comprobó un proceso nuevo")
require(type(cold["network_attempts"]) is int and cold["network_attempts"] == 0,
        "intento de red al reabrir")
require(cold["fields"] == fields, "estado de campos tras reinicio")
require(type(cold["unit_tracks"]) is dict and set(cold["unit_tracks"]) == set(units),
        "perfiles tras reinicio")
for unit in units:
    actual = strings(cold["unit_tracks"][unit], "pistas de " + unit)
    require(Counter(actual) == Counter(expected_tracks[unit]), "pistas erróneas de " + unit)
ready = {k for k, value in fields.items() if value == "ready"}
sources = data["source_keys"]
require(type(sources) is dict and set(sources) == ready and len(ready) == 97,
        "referencias de contenido incompletas")
require(all(type(key) is str and key.strip() for key in sources.values()) and
        len(set(sources.values())) == len(ready), "referencias de prueba no distinguibles")
require(cold["content_keys"] == sources, "contenido incorrecto, cruzado o perdido")

print("Balance válido · 44 créditos · 33 perfiles · 97 campos disponibles · 2 ausencias")
