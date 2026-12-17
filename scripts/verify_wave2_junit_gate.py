#!/usr/bin/env python3
"""Focal JUnit gate for one actual task/variant. Explicit expected IDs, no empty green."""
import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET




def evaluate(expected, reports):
    expected = list(expected)
    problems = []
    if not expected or any(not x or '#' not in x for x in expected) or len(expected) != len(set(expected)):
        raise ValueError('expected must contain unique class#name identifiers')
    if not reports:
        raise ValueError('at least one report is required')
    found = {}
    for path in reports:
        try:
            root = ET.parse(path).getroot()
        except (OSError, ET.ParseError) as e:
            problems.append(f'{path}: unreadable report: {e}')
            continue
        if root.tag not in ('testsuite', 'testsuites'):
            problems.append(f'{path}: unexpected report root {root.tag}')
            continue
        for case in root.iter('testcase'):
            classname, name = case.get('classname'), case.get('name')
            if not classname or not name:
                problems.append(f'{path}: testcase has no class/name')
                continue
            key = f'{classname}#{name}'
            status = ('FAIL' if case.find('failure') is not None or case.find('error') is not None
                      else 'SKIP' if case.find('skipped') is not None else 'PASS')
            found.setdefault(key, []).append(status)
            if status == 'FAIL':
                problems.append(f'{key}: FAIL in {path}')
        # A nonzero suite summary without a concrete failed case is not a green gate.
        for suite in (node for node in root.iter() if node.tag in ('testsuite', 'testsuites')):
            for attr in ('failures', 'errors'):
                value = suite.get(attr, '0')
                try:
                    if int(value) != 0:
                        problems.append(f'{path}: suite {suite.get("name", "?")} {attr}={value}')
                except ValueError:
                    problems.append(f'{path}: invalid {attr} count')
    results = {}
    for key in expected:
        statuses = found.get(key, [])
        results[key] = statuses[0] if len(statuses) == 1 else 'NOT_RUN' if not statuses else 'AMBIGUOUS'
        if results[key] != 'PASS':
            problems.append(f'{key}: {results[key]}')
    return {'pass': not problems, 'expected': results, 'problems': problems,
            'reported_cases': sum(map(len, found.values()))}




def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--expected', required=True, type=Path, help='JSON array of exact class#name strings')
    parser.add_argument('reports', nargs='+', type=Path)
    args = parser.parse_args()
    expected = json.loads(args.expected.read_text(encoding='utf-8'))
    if not isinstance(expected, list) or not all(isinstance(x, str) for x in expected):
        parser.error('expected must be a JSON array of strings')
    result = evaluate(expected, args.reports)
    print(json.dumps(result, indent=2, ensure_ascii=False))
    return 0 if result['pass'] else 1




if __name__ == '__main__':
    raise SystemExit(main())
