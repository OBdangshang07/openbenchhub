"""Route/layout audit with actual isolated API data, plus reviewable mobile screenshots."""
import argparse,json,re
from pathlib import Path
from playwright.sync_api import sync_playwright,expect
from mobile_check_fixtures import fixtures,ROOT,WORK

METRICS="""() => {
 const width=innerWidth;
 const header=document.querySelector('.masthead')?.getBoundingClientRect();
 const brand=document.querySelector('.brand-name'),actions=document.querySelector('.masthead-actions');
 let headerOverlap=false;
 if(brand&&actions&&actions.getBoundingClientRect().width){const range=document.createRange();range.selectNodeContents(brand);headerOverlap=range.getBoundingClientRect().right>actions.getBoundingClientRect().left-2;}
 const tiny=[...document.querySelectorAll('button,.btn,input:not([type=checkbox]):not([type=radio]),select')].filter(el=>{
   const r=el.getBoundingClientRect();return r.width>0&&r.height>0&&r.top<innerHeight&&r.bottom>0&&r.height<40;
 }).map(el=>({label:(el.getAttribute('aria-label')||el.textContent||el.getAttribute('placeholder')||el.tagName).trim().slice(0,60),height:Math.round(el.getBoundingClientRect().height)}));
 const clipped=[...document.querySelectorAll('main button,main .btn,main input,main select')].filter(el=>{
  const r=el.getBoundingClientRect();if(!r.width||!r.height||r.top>innerHeight||r.bottom<0||r.left>=-1&&r.right<=width+1)return false;
  for(let p=el.parentElement;p&&p!==document.body;p=p.parentElement){if(['auto','scroll'].includes(getComputedStyle(p).overflowX))return false;}
  return true;
 }).map(el=>(el.getAttribute('aria-label')||el.textContent||el.tagName).trim().slice(0,80));
 return {overflow:document.documentElement.scrollWidth>width+1,scrollWidth:document.documentElement.scrollWidth,headerHeight:header?Math.round(header.height):null,headerOverlap,tinyTargets:tiny,clippedControls:clipped};
}"""

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--phase',default='after');parser.add_argument('--ui',default='http://localhost:5186');parser.add_argument('--baseline',action='store_true');parser.add_argument('--engine',default='chromium',choices=['chromium','webkit']);parser.add_argument('--compact',action='store_true');parser.add_argument('--only',help='Comma-separated route names for focused rechecks');args=parser.parse_args()
    f=fixtures();ui=args.ui;out=WORK/args.phase;out.mkdir(exist_ok=True)
    front=f['versions']['FRONTEND'];writing=f['versions']['WRITING'];math=f['versions']['MATH']
    dynamic={'benchmark-detail':'/b/'+front['slug'],'benchmark-version':'/b/'+math['slug']+'/v/1.0.0','collection-detail':'/collections/'+f['collection']['id'],'suite-detail':'/suites/'+f['suite']['id'],'suite-edit':'/suites/'+f['suite']['id']+'/edit','model-detail':'/models/'+f['model']['id']+'?scope=SUITE&contextId='+f['suite']['id'],
     'submission-detail':'/submissions/'+f['submissions']['WRITING'][0]['id'],'pairs':'/versions/'+front['id']+'/pairs','compare':'/versions/'+front['id']+'/compare?ids='+','.join(s['id'] for s in f['submissions']['FRONTEND']),
     'version-edit':'/versions/'+f['draft']['id']+'/edit','version-submit':'/versions/'+writing['id']+'/submit','not-found':'/mobile-missing-page'}
    source=(ROOT/'frontend/src/router/index.ts').read_text(encoding='utf-8')
    routes=[]
    for line in source.splitlines():
        m=re.search(r"path: '([^']+)', name: '([^']+)'",line)
        if not m:continue
        path,name=m.groups();path=dynamic.get(name,path)
        if ':' in path:continue
        role='admin' if 'requiresAdmin: true' in line else 'author' if 'requiresAuth: true' in line else 'anonymous'
        routes.append((name,path,role))
    for category in ['FRONTEND','BACKEND','MATH','ALGORITHM','RESEARCH']:
        routes.append(('submission-'+category.lower(),'/submissions/'+f['submissions'][category][0]['id'],'anonymous'))
    if args.baseline:routes=[r for r in routes if r[0] in ['home','explore','benchmark-detail','rankings','suite-detail','model-detail','login','register','submission-detail']]
    if args.only:routes=[r for r in routes if r[0] in args.only.split(',')]
    records=[];errors=[];failed=[]
    with sync_playwright() as p:
        browser=getattr(p,args.engine).launch();pages={}
        for role in ['anonymous','author','admin']:
            page=browser.new_page(viewport={'width':390,'height':844},is_mobile=True,has_touch=True,device_scale_factor=1)
            page.set_default_timeout(10000);page.on('pageerror',lambda error,role=role:errors.append({'role':role,'error':str(error)}));page.on('dialog',lambda dialog:dialog.accept())
            if role!='anonymous' and not args.baseline:
                page.goto(ui+'/login');page.locator('#lg-login').fill(f[role]['user']['login']);page.locator('#lg-pass').fill(f[role]['password']);page.get_by_role('button',name='登录',exact=True).click();expect(page).to_have_url(ui+'/me')
            else:page.goto(ui+'/explore')
            page.wait_for_function('!!document.querySelector("#app")?.__vue_app__')
            pages[role]=page
        for name,path,role in routes:
            page=pages[role];print('AUDIT',name,flush=True)
            page.evaluate('(path)=>{void document.querySelector("#app").__vue_app__.config.globalProperties.$router.push(path)}',path)
            try:
                expect(page).to_have_url(ui+path,timeout=10000)
                page.wait_for_function('document.querySelectorAll(".loading-plate").length===0',timeout=15000)
                page.evaluate('document.fonts.ready')
                page.wait_for_timeout(180)
            except Exception as e:failed.append({'route':name,'stage':'load','error':str(e).split('Call log:')[0][:300]});continue
            for width,height in ([(390,844)] if args.baseline or args.compact else [(320,740),(360,800),(390,844),(430,932),(768,1024),(1280,960)]):
                page.set_viewport_size({'width':width,'height':height});page.wait_for_timeout(100)
                metrics=page.evaluate(METRICS);records.append({'route':name,'path':path,'width':width,'height':height,**metrics})
                if name=='me' and width<=760:
                    order=page.evaluate('''()=>{const r=s=>document.querySelector(s)?.getBoundingClientRect();const id=r('.me-id'),cards=r('.me-drawer'),settings=r('.me-set-name');return !!(id&&cards&&settings&&id.bottom<=cards.top+1&&cards.bottom<=settings.top+1)}''')
                    records[-1]['personalActionOrderCorrect']=order
                    if not order:failed.append({'route':name,'stage':'mobile-action-order','width':width})
                if width==390:
                    page.screenshot(path=str(out/(name+'.png')),full_page=False,timeout=10000)
            page.set_viewport_size({'width':390,'height':844})
        browser.close()
    report={'phase':args.phase,'engine':args.engine,'routes':len(routes),'records':records,'pageErrors':errors,'failedLoads':failed,'productionTouched':False,'overflowCount':sum(r['overflow'] for r in records),'clippedControlCount':sum(len(r['clippedControls']) for r in records),'headerOverlapCount':sum(r['headerOverlap'] for r in records),'smallMobileTargetCount':sum(len(r['tinyTargets']) for r in records if r['width']<=900)}
    (out/'report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps({k:v for k,v in report.items() if k!='records'},ensure_ascii=False))
    if not args.baseline:assert not any([errors,failed,report['overflowCount'],report['clippedControlCount'],report['headerOverlapCount'],report['smallMobileTargetCount']]),'Review saved report for layout failures'

if __name__=='__main__':main()
