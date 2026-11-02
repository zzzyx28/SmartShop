#!/usr/bin/env python3
"""Replay agent cases against a running service; never approve a proposed mutation.
Protocol checks are not semantic accuracy. Use the emitted rubric/answers for human scoring.
"""
import argparse
import json
import os
from pathlib import Path
import statistics
import time
import urllib.error
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parents[1]
STOPPED = {'COMPLETED', 'PARTIALLY_COMPLETED', 'WAITING_USER', 'WAITING_APPROVAL', 'FAILED', 'CANCELLED'}


def request(base, token, path, data=None):
    body = None if data is None else json.dumps(data, ensure_ascii=False).encode()
    headers = {'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'}
    if data is not None:
        headers['Idempotency-Key'] = str(uuid.uuid4())
    req = urllib.request.Request(base.rstrip('/') + path, data=body, headers=headers)
    with urllib.request.urlopen(req, timeout=30) as response:
        return json.load(response)['data']


def check(run, expected):
    errors = []
    tasks = run.get('tasks', [])
    if run['status'] in {'FAILED', 'CANCELLED'}:
        errors.append('run did not produce an answer or clarification')
    if expected.get('noExperts') and tasks:
        errors.append('greeting delegated experts')
    roles = {t['role'] for t in tasks}
    for role in expected.get('requiredRoles', []):
        if role not in roles:
            errors.append('missing required role: ' + role)
    sources = {o['sourceRef'] for t in tasks + run.get('contextTasks', [])
               for o in (t.get('result') or {}).get('observations', []) if o['success']}
    for task in tasks:
        result = task.get('result') or {}
        for fact in result.get('facts', []):
            if not fact.get('sourceRefs') or not set(fact['sourceRefs']).issubset(sources):
                errors.append('invalid evidence citation')
    return errors


def summarize(results):
    turns = [turn for case in results for turn in case.get('turns', [])]
    values = [t['latencyMs'] for t in turns]
    ordered = sorted(values)
    return {
        'cases': len(results), 'turns': len(turns),
        'protocolPassRate': sum(not r['protocolErrors'] for r in results) / max(1, len(results)),
        'meanModelCalls': statistics.mean(t['modelCalls'] for t in turns) if turns else None,
        'meanTokens': statistics.mean(t['tokensUsed'] for t in turns) if turns else None,
        'p50LatencyMs': statistics.median(values) if values else None,
        'p95LatencyMs': ordered[min(len(ordered) - 1, int(len(ordered) * .95))] if ordered else None,
        'semanticAccuracy': (statistics.mean(r['humanScore'] for r in results)
                             if results and all(r.get('humanScore') in (0, 1) for r in results) else None),
        'note': 'Protocol checks only. Fill humanScore against the rubric before claiming task accuracy.'
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', default='http://localhost:8088/api')
    parser.add_argument('--token-env', default='CAMPUS_EVAL_TOKEN')
    parser.add_argument('--label', choices=['static', 'single-pass', 'dynamic'], default='dynamic')
    parser.add_argument('--cases', type=Path, default=ROOT / 'docs/evals/agent-cases.json')
    parser.add_argument('--output', type=Path)
    parser.add_argument('--limit', type=int)
    parser.add_argument('--timeout', type=int, default=180)
    parser.add_argument('--compare', nargs='+', type=Path, help='Compare saved reports without model calls')
    args = parser.parse_args()
    if args.compare:
        for path in args.compare:
            report = json.loads(path.read_text())
            print(json.dumps({'label': report['label'], **summarize(report['results'])}, ensure_ascii=False))
        return
    token = os.environ.get(args.token_env)
    if not token:
        parser.error('Set the JWT environment variable ' + args.token_env)
    cases = json.loads(args.cases.read_text())['cases']
    if args.limit is not None:
        cases = cases[:args.limit]
    results = []
    output = args.output or ROOT / ('docs/evals/results-' + args.label + '.json')
    output.parent.mkdir(parents=True, exist_ok=True)
    for case in cases:
        result = {'id': case['id'], 'rubric': case['rubric'], 'turns': [], 'protocolErrors': [], 'humanScore': None}
        conversation = 'eval-' + str(uuid.uuid4())
        for text in case['turns']:
            try:
                start = time.monotonic()
                run = request(args.base_url, token, '/agent-runs', {'message': text, 'conversationId': conversation})
                run_id = run['id']
                while run['status'] not in STOPPED:
                    if time.monotonic() - start > args.timeout:
                        raise TimeoutError('agent run timed out')
                    time.sleep(.5)
                    run = request(args.base_url, token, '/agent-runs/' + run_id)
                if run.get('planningMode') != args.label.replace('-', '_').upper():
                    result['protocolErrors'].append('service planning mode does not match report label')
                result['protocolErrors'].extend(check(run, case['expected']))
                result['turns'].append({'query': text, 'runId': run_id, 'status': run['status'],
                    'answer': run.get('finalAnswer') or run.get('draftAnswer'), 'operation': run.get('operation'),
                    'answerSourceRefs': run.get('answerSourceRefs', []),
                    'latencyMs': round((time.monotonic() - start) * 1000), 'modelCalls': run.get('modelCalls', 0),
                    'tokensUsed': run.get('tokensUsed', 0), 'rounds': run.get('supervisorRound', 0), 'tasks': run.get('tasks', [])})
                # Free the pending draft; no approval and no business mutation is issued by this harness.
                if run['status'] == 'WAITING_APPROVAL':
                    request(args.base_url, token, '/agent-runs/' + run_id + '/approval', {'approved': False})
            except (urllib.error.URLError, TimeoutError, KeyError, ValueError) as error:
                result['protocolErrors'].append(type(error).__name__)
                break
        results.append(result)
        report = {'label': args.label, 'casesVersion': 1, 'summary': summarize(results), 'results': results}
        output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
        print(case['id'] + ': ' + ('protocol-pass' if not result['protocolErrors'] else 'needs-review'))
        time.sleep(3)  # respect the default gateway's per-user admission limit
    print(json.dumps(summarize(results), ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
