"""Audit resolved Maven coordinates using the public OSV API. No credentials are sent."""
import argparse
import json
from pathlib import Path
import re
import urllib.request


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--maven-list', required=True)
    parser.add_argument('--output', required=True)
    args = parser.parse_args()
    coordinates = []
    for line in Path(args.maven_list).read_text(encoding='utf-8').splitlines():
        match = re.match(r'\s*([\w.\-]+):([\w.\-]+):jar:(?:[\w.\-]+:)?([\w.\-]+):(compile|runtime)\b', line)
        if match:
            group, artifact, version, scope = match.groups()
            coordinates.append({'package': {'name': group+':'+artifact, 'ecosystem': 'Maven'}, 'version': version})
    if not coordinates:
        raise ValueError('No resolved runtime Maven coordinates found')
    results = []
    for start in range(0, len(coordinates), 100):
        batch = coordinates[start:start+100]
        request = urllib.request.Request('https://api.osv.dev/v1/querybatch', data=json.dumps({'queries': batch}).encode(), headers={'Content-Type': 'application/json'})
        with urllib.request.urlopen(request, timeout=60) as response:
            answers = json.load(response)['results']
        if len(answers) != len(batch):
            raise ValueError('Incomplete advisory response')
        results.extend({'coordinate': item, 'advisories': answer.get('vulns', [])} for item, answer in zip(batch, answers))
    report = {'provider': 'OSV', 'packagesChecked': len(results), 'findings': [x for x in results if x['advisories']]}
    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps({'packagesChecked': len(results), 'packagesWithAdvisories': len(report['findings'])}))
    raise SystemExit(1 if report['findings'] else 0)


if __name__ == '__main__':
    main()
