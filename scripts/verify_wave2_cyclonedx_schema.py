#!/usr/bin/env python3
"""Validate BOM against an independently pinned offline CycloneDX 1.5 bundle.
No remote schema retrieval, no claim that syntactic validity is license compliance.
"""
import hashlib
from pathlib import Path

from verify_wave2_fdroid_inventory import parse_json, SHA

NAMES = ('bom-1.5.schema.json', 'spdx.schema.json', 'jsf-0.82.schema.json')
BASE = 'http://cyclonedx.org/schema/'


def validate_bom(bom, directory, lock):
    from jsonschema import Draft7Validator
    from jsonschema.exceptions import SchemaError, ValidationError
    from referencing import Registry, Resource
    from referencing.jsonschema import DRAFT7
    if not isinstance(bom, dict) or bom.get('bomFormat') != 'CycloneDX' or bom.get('specVersion') != '1.5':
        raise ValueError('BOM must declare bomFormat CycloneDX and specVersion 1.5')
    if set(lock) != set(NAMES) or any(not isinstance(v, str) or not SHA.fullmatch(v) for v in lock.values()):
        raise ValueError('schema lock must pin all three CycloneDX 1.5 schemas')
    schemas, hashes = {}, {}
    registry = Registry()  # No remote retrieval callback.
    try:
        for name in NAMES:
            raw = (Path(directory) / name).read_bytes()
            hashes[name] = hashlib.sha256(raw).hexdigest()
            if hashes[name] != lock[name]:
                raise ValueError(f'schema hash mismatch: {name}')
            schema = parse_json(raw)
            if not isinstance(schema, dict):
                raise ValueError('schema root must be an object')
            Draft7Validator.check_schema(schema)
            schemas[name] = schema
            resource = Resource.from_contents(schema, default_specification=DRAFT7)
            registry = registry.with_resource(BASE + name, resource)
            registry = registry.with_resource(BASE.replace('http:', 'https:') + name, resource)
        if schemas[NAMES[0]].get('$id') != BASE + NAMES[0]:
            raise ValueError('unexpected CycloneDX 1.5 schema identity')
        Draft7Validator(schemas[NAMES[0]], registry=registry).validate(bom)
    except (SchemaError, ValidationError) as exc:
        raise ValueError(f'CycloneDX schema validation failed: {exc.message}') from exc
    except Exception as exc:
        # Referencing errors (including unregistered/remote references) must never pass.
        raise ValueError(f'offline schema validation failed: {exc}') from exc
    return hashes
