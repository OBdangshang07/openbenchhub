"""Compare real desktop contexts with the saved pre-mobile source and isolated data."""
from pathlib import Path
import json
from playwright.sync_api import sync_playwright,expect
from mobile_check_fixtures import fixtures,WORK

def main():
    f=fixtures();routes={'home':'/','explore':'/explore','benchmark':'/b/'+f['versions']['FRONTEND']['slug'],'rankings':'/rankings','suite':'/suites/'+f['suite']['id'],'model':'/models/'+f['model']['id']}
    out=WORK/'desktop';out.mkdir(exist_ok=True);records=[];errors=[];fontErrors=[]
    with sync_playwright() as p:
        browser=p.chromium.launch()
        pages={name:browser.new_page(viewport={'width':1280,'height':960},reduced_motion='reduce') for name in ['before','after']}
        for label,page in pages.items():
            page.on('pageerror',lambda e:errors.append(str(e)))
            page.on('response',lambda r:fontErrors.append({'url':r.url,'status':r.status}) if '.woff' in r.url and r.status>=400 else None)
            page.goto('http://localhost:'+('5187' if label=='before' else '5186')+'/explore')
            page.wait_for_function('!!document.querySelector("#app")?.__vue_app__')
        for name,path in routes.items():
            for width,height in [(1280,960),(1440,1080)]:
                pair={}
                for label,page in pages.items():
                    page.set_viewport_size({'width':width,'height':height})
                    page.evaluate('(p)=>{void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(p)}',path)
                    page.wait_for_function('document.querySelectorAll(".loading-plate").length===0');page.wait_for_timeout(150)
                    page.evaluate('document.fonts.ready')
                    pair[label]=page.evaluate('''()=>{const h=document.querySelector('.masthead').getBoundingClientRect(),b=getComputedStyle(document.body),brand=getComputedStyle(document.querySelector('.brand-name'));return {headerHeight:h.height,bodyFont:b.fontFamily,bodySize:b.fontSize,bodyColor:b.color,brandFont:brand.fontFamily,brandSize:brand.fontSize,overflow:document.documentElement.scrollWidth>innerWidth+1}}''')
                    if width==1280:page.screenshot(path=str(out/(label+'-'+name+'.png')),timeout=10000)
                assert pair['before']==pair['after'],(name,width,pair)
                assert not pair['after']['overflow']
                records.append({'route':name,'width':width,'unchangedThemeAndHeader':True})
        browser.close()
    assert not errors and not fontErrors,(errors,fontErrors)
    report={'passed':True,'checks':records,'pageErrors':errors,'fontResourceErrors':fontErrors,'actualDesktopPointer':True,'productionTouched':False}
    (out/'report.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(json.dumps(report))

if __name__=='__main__':main()
