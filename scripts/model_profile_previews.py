"""Capture unmodified real-browser detail/leaderboard panels from public demo fixtures."""
import json
from pathlib import Path
from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / '.runtime/model-profile-20260924'
SHOTS = WORK / 'previews'


def main():
    f = json.loads((WORK / 'public-fixtures.json').read_text(encoding='utf-8'))
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={'width':1280, 'height':960}, device_scale_factor=1)
        page.goto('http://127.0.0.1:5176/models/'+f['atlas']['id'])
        expect(page.locator('.score-big')).to_have_text('78.17')
        page.wait_for_load_state('networkidle')
        page.evaluate('document.fonts.ready')
        panel = page.locator('.profile-grid').bounding_box()
        start = page.locator('main').bounding_box()['y']
        page.screenshot(path=str(SHOTS/'model-detail-overview-1280.png'), full_page=True, clip={'x':0, 'y':start, 'width':1280, 'height':panel['y']+panel['height']-start+28})
        cards = page.locator('.result-block')
        a, b = cards.first.bounding_box(), cards.nth(3).bounding_box()
        page.screenshot(path=str(SHOTS/'model-benchmark-results-1280.png'), full_page=True, clip={'x':0, 'y':a['y']-160, 'width':1280, 'height':b['y']+b['height']-a['y']+180})
        browser.close()
    print('Captured real model overview and benchmark-results panels; isolated synthetic data only.')


if __name__ == '__main__':
    main()
