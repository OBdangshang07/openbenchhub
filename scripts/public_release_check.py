"""Read-only public release smoke: HTML metadata, protocol routing, preview, privacy and real browsers."""
import argparse,html,json
from pathlib import Path
from urllib.parse import urlparse
import requests
from playwright.sync_api import sync_playwright,expect


def main():
    parser=argparse.ArgumentParser();parser.add_argument('--site',default='https://openbenchhub.com');parser.add_argument('--engine',choices=['chromium','webkit'],default='chromium');parser.add_argument('--output',required=True);args=parser.parse_args()
    site=args.site.rstrip('/');assert urlparse(site).scheme=='https';out=Path(args.output);out.mkdir(parents=True,exist_ok=True);session=requests.Session();checks=[]
    def get(path,status=200):
        result=session.get(site+path,timeout=30);assert result.status_code==status,(path,result.status_code);return result
    def api(path):return get('/api/v1'+path).json()
    for path in ['/','/explore','/rankings','/models','/suites','/agent']:
        response=get(path);assert 'id="app"' in response.text and 'og:title' in response.text and '@vite/client' not in response.text
        assert response.headers.get('X-Content-Type-Options')=='nosniff';assert session.head(site+path,timeout=20).status_code==200
    checks.append('built public pages return server-readable metadata and successful HEAD')
    get('/sitemap.xml');assert 'Sitemap:' in get('/robots.txt').text
    for path in ['/internal/worker/jobs','/actuator/health','/assets/absent-release-probe.js']:get(path,404)
    get('/api/v1/auth/browser/session',401);get('/api/v1/admin/workbench',401);get('/api/v1/notifications',401);get('/api/v1/assets/manage',401)
    checks.append('internal routes and private account/admin data remain protected')
    assert not api('/auth/recovery/capabilities')['enabled']
    assert get('/agent.md').headers['Content-Type'].startswith('text/markdown');assert get('/agent/client.zip').content[:2]==b'PK'
    checks.append('email remains unconfigured and Agent documents/client are available')
    routes={'rankings':'/rankings','explore':'/explore','models':'/models','login':'/login','register':'/register','recovery':'/reset-password'}
    items=api('/benchmarks?size=1')['items']
    if items:
        card=items[0];path='/b/'+card['slug'];routes['benchmark']=path
        assert card['title'] in html.unescape(get(path).text)
        protocol='/b/'+card['slug']+'/versions/'+card['number'];manifest=get(protocol+'/benchmark.json');assert manifest.headers['Content-Type'].startswith('application/json')
        assert get(protocol+'/agent.md').headers['Content-Type'].startswith('text/markdown');checks.append('existing benchmark uses its real title and fixed Agent protocol')
        submissions=api('/versions/'+card['versionId']+'/submissions?size=1')['items']
        if submissions:
            submission=submissions[0];routes['submission']='/submissions/'+submission['id']
            if submission.get('previewUrl'):
                preview=session.get(submission['previewUrl'],timeout=30);assert preview.status_code==200
                assert 'sandbox allow-scripts' in preview.headers['Content-Security-Policy'] and 'allow-same-origin' not in preview.headers['Content-Security-Policy']
                assert not preview.headers.get('Set-Cookie');checks.append('existing artifact preview retains sandbox and separate origin')
    models=api('/model-identities?size=1')['items']
    if models:routes['model']='/models/'+models[0]['id']
    suites=api('/suites?size=1')['items']
    if suites:routes['suite']='/suites/'+suites[0]['id']
    errors=[];server_errors=[];records=[]
    with sync_playwright() as p:
        browser=getattr(p,args.engine).launch();page=browser.new_page(viewport={'width':390,'height':844},is_mobile=True,has_touch=True);page.set_default_timeout(25000)
        page.on('pageerror',lambda e:errors.append(str(e)));page.on('response',lambda r:server_errors.append({'url':r.url,'status':r.status}) if r.status>=500 else None)
        for name,path in routes.items():
            page.goto(site+path);expect(page.locator('main')).to_be_visible();page.wait_for_function('document.querySelectorAll(".loading-plate").length===0');page.evaluate('document.fonts.ready')
            for width,height in [(390,844),(1280,960)]:
                page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(150);assert page.evaluate('document.documentElement.scrollWidth<=innerWidth+1'),(name,width)
                records.append({'route':name,'width':width})
                if width==390:page.screenshot(path=str(out/(name+'.png')))
            page.set_viewport_size({'width':390,'height':844})
        page.goto(site+'/admin');expect(page).to_have_url(__import__('re').compile(r'/login\?'))
        browser.close()
    assert not errors and not server_errors,(errors,server_errors)
    report={'engine':args.engine,'site':site,'checks':checks,'browserChecks':records,'pageErrors':errors,'serverErrors':server_errors,'productionWrites':False}
    (out/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps({'engine':args.engine,'checks':len(checks),'browserChecks':len(records),'pageErrors':errors,'productionWrites':False}))


if __name__=='__main__':main()
