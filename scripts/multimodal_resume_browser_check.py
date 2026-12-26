"""Interrupt then refresh/reselect/resume a real browser upload, isolated fixtures only."""
import json
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/multimodal-check'
WEB = 'http://127.0.0.1:5178'


def main():
    user = json.loads((WORK / 'accounts.json').read_text(encoding='utf-8'))['author']
    source = WORK / 'large/noise-01.png'
    confirmed, resumed, errors = [], [], []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        context = browser.new_context(viewport={'width':390, 'height':844})
        response = context.request.post(WEB+'/api/v1/auth/browser/login', data={'login':user['login'], 'password':user['password']}, headers={'Origin':WEB, 'X-OBH-Browser':'1'})
        assert response.status == 200
        page = context.new_page()
        page.on('pageerror', lambda e: errors.append(str(e)))
        page.goto(WEB+'/new/benchmark')
        page.locator('#spec-category').select_option('MULTIMODAL')
        page.locator('.image-upload input[type=file]').first.set_input_files(str(source))
        pattern = '**/api/v1/image-uploads/*/files/*/parts/*'
        accepted = False
        def interrupt(route):
            nonlocal accepted
            if not accepted:
                accepted = True
                reply = route.fetch()
                assert reply.status == 200, reply.status
                confirmed.append(route.request.url)
                route.fulfill(response=reply)
            else:
                route.abort('internetdisconnected')
        page.route(pattern, interrupt)
        page.get_by_role('button', name='上传图片集', exact=True).click()
        expect(page.locator('.image-upload .err')).to_be_visible(timeout=30000)
        assert len(confirmed) == 1, {'confirmed':len(confirmed), 'error':page.locator('.image-upload .err').inner_text()}
        page.unroute(pattern, interrupt)
        page.reload()
        page.locator('#spec-category').select_option('MULTIMODAL')
        expect(page.get_by_role('button', name='继续上传 / 检查进度', exact=True)).to_be_visible()
        page.locator('.image-upload input[type=file]').first.set_input_files(str(source))
        page.on('request', lambda r: resumed.append(r.url) if r.method=='PUT' and '/parts/' in r.url else None)
        page.get_by_role('button', name='继续上传 / 检查进度', exact=True).click()
        expect(page.get_by_text('1 张图片已就绪。', exact=True)).to_be_visible(timeout=90000)
        assert not set(confirmed).intersection(resumed), 'Confirmed chunk was sent again'
        assert len(resumed) == 3, resumed
        assert not errors, errors
        page.screenshot(path=str(WORK/'previews/browser-refresh-resume-390.png'), full_page=True)
        browser.close()
    report = {'syntheticOnly':True, 'productionTouched':False, 'sourceBytes':source.stat().st_size, 'interruptedConfirmedChunks':len(confirmed), 'resumedChunks':len(resumed), 'confirmedChunksNotResent':True, 'refreshReselectResume':True, 'pageErrors':errors}
    (WORK/'browser-resume-verification.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps(report))


if __name__=='__main__':main()
