#!/usr/bin/env python3
"""Verify resolved external artifact identities against an explicit human-reviewed ledger.
No inferred licenses, no approval from a dependency name. This is not APK content audit.
"""
import argparse
import hashlib
import json
import re
from pathlib import Path

DENIED = re.compile(r'^(com\.google\.(android\.(gms|play)|firebase)(\.|:)|.*(?:AGPL|DIRETTA|Sooloos))', re.I)
SHA = re.compile(r'[a-f0-9]{64}\Z')


def parse_json(raw):
    def pairs(items):
        out = {}
        for key, value in items:
            if key in out:
                raise ValueError(f'duplicate key: {key}')
            out[key] = value
        return out
    def reject_constant(value):
        raise ValueError(f'invalid JSON constant: {value}')
    return json.loads(raw.decode('utf-8'), object_pairs_hook=pairs,
                      parse_constant=reject_constant)


def load(path):
    return parse_json(Path(path).read_bytes())


def canonical_license(expression):
    # SPDX syntax/known IDs is only a prerequisite, not a legal decision.
    from packaging.licenses import canonicalize_license_expression
    if not isinstance(expression, str) or not expression.strip() or re.search(r'LicenseRef-|DocumentRef-', expression, re.I):
        raise ValueError('custom or absent SPDX expression requires separate review')
    return canonicalize_license_expression(expression)


def valid_artifact_name(name):
    return (isinstance(name, str) and bool(name) and name not in {'.', '..'}
            and name.strip() == name and not any(ord(c) < 32 or ord(c) == 127 or c in '/\\' for c in name))


def inventory_graph(report):
    if report['schema'] != 'michi-fdroid-resolved-v1' or report['configuration'] != 'fdroidReleaseRuntimeClasspath':
        raise ValueError('wrong variant or schema')
    for n in report['components']:
        if not isinstance(n['id'], str) or not n['id'].strip() or n['id'].strip() != n['id'] or any(ord(c) < 32 or ord(c) == 127 for c in n['id']) or type(n['external']) is not bool:
            raise ValueError('invalid component identity or external flag')
        if not n['external'] and n['coordinate'] is not None:
            raise ValueError('internal component has external coordinate')
    nodes = {n['id']: n for n in report['components']}
    if len(nodes) != len(report['components']) or report['root'] not in nodes:
        raise ValueError('duplicate/missing graph nodes')
    if nodes[report['root']]['external']:
        raise ValueError('root must be the application component')
    external = {i: n['coordinate'] for i, n in nodes.items() if n['external']}
    if not external or len(set(external.values())) != len(external):
        raise ValueError('empty/ambiguous external coordinates')
    for coordinate in external.values():
        if not isinstance(coordinate, str) or len(coordinate.split(':')) != 3 or any(not p or p.strip() != p or any(c.isspace() for c in p) for p in coordinate.split(':')) or DENIED.search(coordinate):
            raise ValueError(f'forbidden or malformed coordinate: {coordinate}')
    adjacency = {i: set() for i in nodes}
    edges = set()
    for e in report['edges']:
        if e['from'] not in nodes or e['to'] not in nodes:
            raise ValueError('dangling dependency edge')
        request = e['requested']
        if not isinstance(request, str) or not request.strip() or any(ord(c) < 32 or ord(c) == 127 for c in request):
            raise ValueError('invalid dependency selector')
        edge = (e['from'], e['to'], request)
        if edge in edges:
            raise ValueError('duplicate dependency edge')
        edges.add(edge)
        adjacency[e['from']].add(e['to'])
    seen, todo = set(), [report['root']]
    while todo:
        node = todo.pop()
        if node in seen:
            continue
        seen.add(node)
        todo.extend(adjacency[node] - seen)
    if seen != set(nodes):
        raise ValueError('unreachable dependency components')
    actual = {coordinate: [] for coordinate in external.values()}
    for a in report['artifacts']:
        if a['component'] not in external or not SHA.fullmatch(a['sha256']) or type(a['bytes']) is not int or a['bytes'] <= 0:
            raise ValueError('invalid artifact')
        if not valid_artifact_name(a['name']):
            raise ValueError('invalid artifact name')
        key = (a['name'], a['sha256'], a['bytes'])
        items = actual[external[a['component']]]
        if key in items or any(item[0] == key[0] for item in items):
            raise ValueError('duplicate/ambiguous artifact basename')
        items.append(key)
    return actual, nodes, edges


def inventory_delta(previous, current):
    old, old_nodes, old_edges = inventory_graph(previous)
    new, new_nodes, new_edges = inventory_graph(current)
    return {
        'addedCoordinates': sorted(new.keys() - old.keys()),
        'removedCoordinates': sorted(old.keys() - new.keys()),
        'changedArtifacts': {c: {'before': sorted(old[c]), 'after': sorted(new[c])}
                             for c in sorted(old.keys() & new.keys()) if sorted(old[c]) != sorted(new[c])},
        'addedEdges': sorted(new_edges - old_edges),
        'removedEdges': sorted(old_edges - new_edges),
        'addedNodes': sorted(new_nodes.keys() - old_nodes.keys()),
        'removedNodes': sorted(old_nodes.keys() - new_nodes.keys()),
        'changedNodes': sorted(k for k in old_nodes.keys() & new_nodes.keys() if old_nodes[k] != new_nodes[k]),
        'rootChanged': previous['root'] != current['root'],
        'approval': 'NOT_TRANSFERRED',
    }


def verify(report, ledger):
    actual, _, _ = inventory_graph(report)
    if ledger['schema'] != 'michi-fdroid-license-review-v1' or set(ledger['reviews']) != set(actual):
        raise ValueError('review coverage must match every resolved external component exactly')
    for coordinate, artifacts in actual.items():
        review = ledger['reviews'][coordinate]
        if review['decision'] != 'approved' or not review['licenseExpression'].strip() or not review['evidence'].strip():
            raise ValueError(f'not reviewed: {coordinate}')
        if DENIED.search(review['licenseExpression']) or re.search(r'\b(?:UNKNOWN|NOASSERTION|NONE)\b', review['licenseExpression'], re.I):
            raise ValueError(f'unsupported or unknown license: {coordinate}')
        canonical_license(review['licenseExpression'])
        approved = []
        for a in review['artifacts']:
            if (not valid_artifact_name(a['name']) or not isinstance(a['sha256'], str)
                    or not SHA.fullmatch(a['sha256']) or type(a['bytes']) is not int or a['bytes'] <= 0):
                raise ValueError(f'invalid reviewed artifact: {coordinate}')
            approved.append((a['name'], a['sha256'], a['bytes']))
        if artifacts and review.get('metadataOnly', False) is not False:
            raise ValueError(f'component with artifact cannot be metadata-only: {coordinate}')
        if sorted(approved) != sorted(artifacts):
            raise ValueError(f'artifact identity changed: {coordinate}')
        if not artifacts and review.get('metadataOnly') is not True:
            raise ValueError(f'metadata-only component needs explicit review: {coordinate}')
    return len(actual), sum(map(len, actual.values()))


def cyclonedx(report, ledger):
    """CycloneDX 1.5 for the resolved graph, not a claim about final APK bytes."""
    import uuid
    refs = {n['id']: 'urn:uuid:' + str(uuid.uuid5(uuid.NAMESPACE_URL, 'michi-fdroid:' + n['id']))
            for n in report['components']}
    children = {i: set() for i in refs}
    for e in report['edges']:
        children[e['from']].add(refs[e['to']])
    def component(n):
        item = {'type': 'library', 'bom-ref': refs[n['id']], 'name': n['id']}
        if n['external']:
            group, name, version = n['coordinate'].split(':')
            review = ledger['reviews'][n['coordinate']]
            item.update(group=group, name=name, version=version,
                        licenses=[{'expression': canonical_license(review['licenseExpression'])}],
                        properties=[{'name': 'michi:license:review-evidence', 'value': review['evidence']}])
            # Distinct artifact hashes are not hashes of a single library as a whole.
            files = []
            for a in review['artifacts']:
                ref = 'urn:uuid:' + str(uuid.uuid5(uuid.NAMESPACE_URL, item['bom-ref'] + ':' + a['name'] + ':' + a['sha256']))
                files.append({'type': 'file', 'name': a['name'], 'bom-ref': ref,
                              'hashes': [{'alg': 'SHA-256', 'content': a['sha256']}],
                              'properties': [{'name': 'michi:artifact:bytes', 'value': str(a['bytes'])}]})
            if files:
                item['components'] = files
        return item
    root = next(n for n in report['components'] if n['id'] == report['root'])
    root_component = component(root)
    root_component['type'] = 'application'
    return {'bomFormat': 'CycloneDX', 'specVersion': '1.5', 'version': 1,
            'metadata': {'component': root_component, 'properties': [
                {'name': 'michi:scope', 'value': 'fdroidReleaseRuntimeClasspath; resolved external artifacts, not APK'},
                {'name': 'michi:inventory:sha256', 'value': ledger['inventorySha256']}]},
            'components': [component(n) for n in report['components'] if n['id'] != report['root']],
            'dependencies': [{'ref': refs[i], 'dependsOn': sorted(children[i])} for i in sorted(refs)]}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('inventory')
    parser.add_argument('review')
    parser.add_argument('--cyclonedx', help='write approved resolved graph to a new BOM file')
    parser.add_argument('--schema-dir', help='directory of locally provisioned CycloneDX 1.5 schemas')
    parser.add_argument('--schema-lock', help='independently pinned SHA-256 map for the schema bundle')
    parser.add_argument('--previous-inventory', help='optional previous inventory, for draft delta only')
    parser.add_argument('--draft-review', action='store_true', help='write an UNREVIEWED ledger to a new path')
    args = parser.parse_args()
    try:
        inventory_raw = Path(args.inventory).read_bytes()
        inventory = parse_json(inventory_raw)
        inventory_sha = hashlib.sha256(inventory_raw).hexdigest()
        if args.previous_inventory and not args.draft_review:
            raise ValueError('previous inventory is for draft review only')
        if args.draft_review:
            inventory_graph(inventory)
            delta = {}
            if args.previous_inventory:
                old_raw = Path(args.previous_inventory).read_bytes()
                delta = {'previousInventorySha256': hashlib.sha256(old_raw).hexdigest(),
                         'delta': inventory_delta(parse_json(old_raw), inventory)}
            reviews = {}
            for node in inventory['components']:
                if not node['external']:
                    continue
                coordinate = node['coordinate']
                if coordinate in reviews:
                    raise ValueError('duplicate coordinate')
                artifacts = [{k: a[k] for k in ('name', 'sha256', 'bytes')} for a in inventory['artifacts'] if a['component'] == node['id']]
                reviews[coordinate] = {'decision': 'unreviewed', 'licenseExpression': '', 'evidence': '',
                                       'metadataOnly': False, 'artifacts': artifacts}
            with Path(args.review).open('x', encoding='utf-8') as f:
                json.dump({'schema': 'michi-fdroid-license-review-v1', 'inventorySha256': inventory_sha, 'reviews': reviews, **delta}, f, indent=2, sort_keys=True)
                f.write('\n')
            print('UNREVIEWED ledger generated; no license approval or distribution authorization.')
            return 0
        ledger = load(args.review)
        if ledger['inventorySha256'] != inventory_sha:
            raise ValueError('review not bound to exact inventory bytes')
        components, artifacts = verify(inventory, ledger)
        if args.cyclonedx:
            if not args.schema_dir or not args.schema_lock:
                raise ValueError('CycloneDX export requires pinned local schema bundle and lock')
            from verify_wave2_cyclonedx_schema import validate_bom
            bom = cyclonedx(inventory, ledger)
            schema_hashes = validate_bom(bom, args.schema_dir, load(args.schema_lock))
            print('PASS: CycloneDX 1.5 schema validation against pinned local bundle:', json.dumps(schema_hashes, sort_keys=True))
            with Path(args.cyclonedx).open('x', encoding='utf-8') as f:
                json.dump(bom, f, indent=2, sort_keys=True)
                f.write('\n')
    except (OSError, ValueError, TypeError, KeyError, ImportError) as error:
        print(f'FAIL: {error}')
        return 1
    print(f'PASS: {components} external components / {artifacts} artifacts match reviewed ledger. APK/native packaging audit NOT_RUN.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
