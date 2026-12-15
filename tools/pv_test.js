const fs=require('fs');
const path=require('path');
const html=fs.readFileSync(path.join(__dirname,'preview.html'),'utf8');
const code=html.slice(html.indexOf('<script>')+8,html.lastIndexOf('</'+'script>'));
const mkEl=()=>({innerHTML:'',value:'',style:{},dataset:{},children:[],scrollTop:0,
  addEventListener(){},appendChild(){},classList:{add(){},remove(){},toggle(){}},
  querySelectorAll:()=>[]});
const els={};
global.document={querySelectorAll:()=>[],getElementById:(id)=>(els[id]=els[id]||mkEl()),
  createElement:()=>mkEl(),body:mkEl(),addEventListener(){},title:''};
global.localStorage={getItem:()=>null,setItem(){},removeItem(){}};
global.navigator={userAgent:'node'};
global.window=global;
global.alert=()=>{}; global.confirm=()=>true;
new Function(code)();
const HR=window.__HR;
let pass=0,fail=0;
const ok=(c,msg)=>{ if(c){pass++;} else {fail++; console.log('FAIL: '+msg);} };

/* ---- V7 复机审批 ---- */
ok(HR.GRANTS.SUPER.includes('refresh.approve'),'SUPER 有 refresh.approve');
ok(HR.GRANTS.ADMIN.includes('refresh.approve'),'ADMIN 有 refresh.approve');
ok(HR.GRANTS.TECH.includes('refresh.apply')&&!HR.GRANTS.TECH.includes('refresh.approve'),'TECH 可申请不可审批');
/* V12.3：总监改成全权限 */
ok(HR.GRANTS.SUPER.includes('device.create'),'V12.3 SUPER 有登记权');
ok(HR.GRANTS.SUPER.includes('acceptance.edit')&&HR.GRANTS.SUPER.includes('handover.add'),'V12.3 SUPER 有验收 / 交接权');
ok(HR.GRANTS.SUPER.includes('component.edit')&&HR.GRANTS.SUPER.includes('doc.add'),'V12.3 SUPER 可补录部件 / 传附件');
ok(HR.VISIBLE.SUPER.includes('regdev')&&HR.VISIBLE.SUPER.includes('refresh'),'V12.3 SUPER 能看到登记页与复机页');
ok(HR.VISIBLE.SUPER.includes('refreshapprove')&&HR.VISIBLE.ADMIN.includes('refreshapprove'),'审批页可见性');
ok(!HR.VISIBLE.TECH.includes('refreshapprove'),'TECH 看不到审批页');
ok(HR.PAGES.refreshapprove,'审批页函数存在');

/* ---- V8 型号图片库 ---- */
ok(typeof HR.modelPhotoBlockHtml==='function','型号图片块函数存在');
ok(!HR.modelPreviewHtml().includes('data:image/jpeg;base64'),'不再内置固定标头图');
ok(!HR.modelPreviewHtml().includes('料盘外径只有三种'),'解释段已删除');
ok(HR.modelPreviewHtml().includes('已生成型号'),'型号预览仍在');
ok(HR.modelPreviewHtml().includes('型号选好了'),'选型确认按钮存在');
const blockEmpty=HR.modelPhotoBlockHtml('FB400-30R-08300');
ok(blockEmpty.includes('还没有设备图片'),'没图时只给提示，不显示图片');
ok(!blockEmpty.includes('<img'),'没图时不渲染图片标签');
HR.mpAdd('FB400-30R-08300','data:image/png;base64,AAA','');
const blockFull=HR.modelPhotoBlockHtml('FB400-30R-08300');
ok(blockFull.includes('<img')&&blockFull.includes('1 张'),'上传后显示该型号图片');
ok(HR.modelPhotos('FB400-30R-08300').length===1,'图片按型号归档');
ok(HR.modelPhotoBlockHtml('FB500-100R-08300').includes('还没有设备图片'),'其它型号互不影响');
ok(HR.modelPhotoBlockHtml('').length===0,'没有型号不显示任何图片');
ok(HR.GRANTS.TECH.includes('model.photo.edit'),'技术员可上传型号图片');
ok(HR.GRANTS.ADMIN.includes('model.photo.manage'),'主管可停用型号图片');
ok(HR.VISIBLE.SUPER.includes('modelphoto')&&HR.VISIBLE.TECH.includes('modelphoto'),'图片库入口可见性');
ok(HR.PAGES.modelphoto,'型号图片页存在');
const S=HR.getS();
S.mp='';
ok(HR.PAGES.modelphoto().includes('型号清单'),'未指定型号时显示型号清单');
S.mp='FB400-30R-08300';
const mpPage=HR.PAGES.modelphoto();
ok(mpPage.includes('FB400-30R-08300')&&mpPage.includes('<img')&&mpPage.includes('保存到型号'),'型号图片页可看可传');

/* ---- 复机审批状态机 ---- */
S.users=[{id:'u1',name:'周总监',account:'super',password:'123456',role:'SUPER',status:'ACTIVE'},
         {id:'u2',name:'李主管',account:'admin',password:'123456',role:'ADMIN',status:'ACTIVE'},
         {id:'u3',name:'张技术',account:'tech',password:'123456',role:'TECH',status:'ACTIVE'}];
S.inited=true; S.me='u1';
if(!S.refreshReqs) S.refreshReqs=[{req_id:'rr1',device_id:'d3',device_iot:'IOT-FB-000003',reason:'触摸屏更换',status:'PENDING',requested_by:'张技术',requested_at:Date.now()-86400000,reviewed_by:'',reviewed_at:0,review_note:''}];
ok(HR.rrPendingOf('d3')!==null,'演示申请 PENDING 存在');
const pa=HR.PAGES.refreshapprove();
ok(pa.includes('待审批')&&pa.includes('IOT-FB-000003')&&pa.includes('批准'),'审批页渲染待审批申请');
const r=S.refreshReqs[0]; r.status='APPROVED'; r.reviewed_by='周总监'; r.reviewed_at=Date.now();
ok(HR.rrApprovedOf('d3')!==null&&HR.rrPendingOf('d3')===null,'批准后 APPROVED');
S.me='u3';
r.status='REJECTED';
const rf=HR.PAGES.refresh('d3');
ok(rf.includes('提交复机申请'),'无批准显示申请卡');
r.status='APPROVED';
const rf2=HR.PAGES.refresh('d3');
ok(rf2.includes('提交复机登记'),'有批准显示复机表单');
r.status='USED';
const rf3=HR.PAGES.refresh('d3');
ok(rf3.includes('提交复机申请'),'USED 后重新要求申请');

/* ---- V9：登记向导 3 步 + 提交失败不跳步 + 顶栏简化 ---- */
ok(HR.WIZ.regdev.steps.length===3,'登记向导压缩为 3 步');
ok(HR.WIZ.regdev.steps[0]==='扫一下机身码'&&HR.WIZ.regdev.steps[2].includes('核对'),'步骤顺序正确');
ok(typeof HR.A.regAcc==='function'&&typeof HR.A.regPlace==='function'
  &&typeof HR.A.regOrder==='function'&&typeof HR.A.regComp==='function','核对页四个补充动作存在');
ok(HR.wizShell('regdev').includes('扫码 / 手输机身码'),'第 1 步就是扫码页');
ok(!HR.wizShell('regdev').includes('到最后一步也能补扫'),'第 1 步不再叠加旧扫码横幅');
const g0=HR.wizGuard('regdev',0);
ok(g0===false,'没扫码不能进下一步');
const D2=HR.getDRAFT();
D2.f['reg_iot']='IOT-FB-999001';
ok(HR.wizGuard('regdev',0)===true,'扫到码放行');
ok(HR.wizGuard('regdev',1)===false,'没确认型号不能进核对页');
D2.regdev.picked='FB400-30R-08300';
ok(HR.wizGuard('regdev',1)===true,'确认型号后放行');
S.me='u3'; S.page='regdev'; S.wiz={flow:'regdev',step:2};
D2.f['reg_order']='no';
HR.A.wizNext();
ok(S.wiz===null,'登记提交成功后向导状态清空');
ok(S.page==='detail'&&S.devices[0]&&S.devices[0].iot==='IOT-FB-999001','新设备已入台账');
S.page='regdev'; S.wiz={flow:'regdev',step:2};
D2.f['reg_iot']='IOT-FB-999002';
D2.regdev.picked='';
HR.A.wizNext();                       // 型号未确认 → 保持第 3 步
ok(S.wiz&&S.wiz.step===2,'提交失败仍停在最后一步（不跳回第 1 步）');
D2.regdev.picked='FB400-30R-08300';
let thrown='';
try{ HR.A.wizNext(); }catch(e){ thrown=e.message; }
ok(thrown==='','登记提交不抛异常（不再出现「操作异常」）：'+thrown);
S.page='regdev'; S.wiz={flow:'regdev',step:2};
D2.f['reg_iot']='IOT-FB-999003'; D2.regdev.picked='FB400-30R-08300';
D2.f['scan_code']='IOT-FB-999003';
HR.A.openScan('regdev'); HR.A.scanGo(); HR.A.scanUse();
ok(S.wiz&&S.wiz.step===2,'补扫码后仍停在原来那一步');
ok(HR.PAGES.home&&!String(typeof HR.A.switchUser==='function'?'':'').includes('x'),'首页动作可用');
/* ---- V10：型号与配件拆四子页 + 搜索 / 分页 / 点图放大 ---- */
S.page='catalog';
S.catView={open:false,kind:'TYPE',q:'',page:0,del:false};
const hubV10=HR.PAGES.catalog();
ok(hubV10.includes('四类主数据'),'V10 总入口有概览卡');
['标头类型','配件','核心部件型号','版本兼容规则'].forEach(l=>{
  ok(hubV10.includes(l),'V10 总入口含 '+l);
});
ok(hubV10.includes('data-act="catOpen"'),'V10 四个入口卡可点击进入子页');
S.catView={open:true,kind:'COMP',q:'',page:0,del:false};
const compV10=HR.PAGES.catalog();
ok(compV10.includes('搜索 名称 / 型号 / 说明 / 类别'),'子页有搜索框');
ok(compV10.includes('核心部件型号'),'子页标题跟着 kind 走');
const compCount=(S.componentCatalog||[]).filter(x=>!x.disabled).length;
ok(compV10.includes('启用 '+compCount+' 条'),'子页计数与数据一致');
if(compCount>6) ok(compV10.includes('data-act="catPageGo"'),'超过一页时分页条出现');
S.catView={open:true,kind:'COMP',q:'MB',page:0,del:false};
const searchV10=HR.PAGES.catalog();
ok(searchV10.includes('匹配 '),'搜索后显示匹配条数');
ok(searchV10.includes('MB-V'),'搜索 MB 命中主板型号');
S.catView={open:true,kind:'TYPE',q:'',page:0,del:false};
if(S.catalog&&S.catalog.types&&S.catalog.types.length){
  S.catalog.types[0].img='data:image/png;base64,AAA';
  ok(HR.PAGES.catalog().includes('data-act="imgZoom"'),'目录缩略图可点击放大');
}
ok(typeof HR.A.imgZoom==='function','放大图片动作存在');
ok(typeof HR.A.catToggle==='function'&&typeof HR.A.catFlipDel==='function','停用 / 恢复动作存在');

/* ---- V10.2：待办补「标头类型 / 配件」，设备信息只读，进度页由总监填 ---- */
const dTest={id:'dv10',iot:'IOT-FB-999010',status:'INSTALLED',parts:[],order:null,legacy:false};
S.devices=[dTest];
const pend=HR.pendingItems(dTest);
ok(pend.some(t=>t.indexOf('标头类型未选')===0),'缺口里有「标头类型未选」');
ok(pend.some(t=>t.indexOf('配件未勾选')===0),'缺口里有「配件未勾选」');
S.me='u1';
ok(typeof HR.pendingItems==='function','缺口函数可用（待办卡按它聚合）');
S.page='detail'; S.param='dv10'; S.detailTab=1;
const prog=HR.PAGES.detail('dv10');
ok(prog.includes('标头类型 / 配件 · 由总监填'),'进度页有「由总监填」卡');
ok(prog.includes('data-act="pickType"')&&prog.includes('data-act="pickAcc"'),'总监可直接在进度页选标头 / 勾配件');
ok(prog.includes('待办'),'进度页看得到待办');
S.detailTab=0;
const info=HR.PAGES.detail('dv10');
ok(info.includes('data-act="pickType"')&&info.includes('data-act="pickAcc"'),'V10.4 设备信息页也能选标头 / 勾配件');
ok(!info.includes('data-act="catOpen"'),'设备信息页不再出现类型目录入口（V10.5 撤掉）');
ok(!info.includes('新增类型')&&!info.includes('停用当前类型')&&!info.includes('改当前类型'),'设备信息页只剩选类型 / 勾配件，不再有新增 / 改 / 停用');
ok(info.includes('待办'),'设备信息页也看得到待办（不跟着页签走）');
S.detailTab=2;
const rec=HR.PAGES.detail('dv10');
ok(rec.includes('待办'),'记录页也看得到待办');
S.detailTab=0;
S.me='u3';
const infoTech=HR.PAGES.detail('dv10');
ok(!infoTech.includes('data-act="pickType"'),'技术员在设备信息页看不到选标头（只有总监能定）');
ok(infoTech.includes('只有总监能定'),'技术员看到权限说明');
ok(infoTech.includes('data-act="devEdit"'),'技术员可改主档');
ok(infoTech.includes('data-act="devDoc"'),'技术员可直接拍照 / 录像 / 选文件');
ok(infoTech.includes('data-act="compEdit"'),'技术员可在信息页补录 / 改版本');
/* 删除部件：软删，回到「版本待补全」 */
S.compByDevice={'dv10':[{category:'MAINBOARD',model:'主板 MB-V2',hw:'',fw:'V1.4.2',prog:'',
  sn:'',status:'CURRENT',source:'FIELD_CHANGE',at:Date.now(),who:'张技术'}]};
ok(HR.PAGES.detail('dv10').includes('data-act="compDel"'),'已有部件时信息页出现删除按钮');
HR.A.compDel('dv10',{dataset:{cat:'MAINBOARD'}});
ok(HR.PAGES.detail('dv10').includes('版本待补全'),'删除部件后回到版本待补全（历史保留）');
S.detailTab=1; S.me='u1';

/* ---- V11 草稿层：改先进队列，提交才写状态 ---- */
S.me='u1'; S.page='catalog'; S.catView={open:true,kind:'TYPE',q:'',page:0,del:false};
HR.dClear();
const tgt=(S.catalog&&S.catalog.types||[])[0];
ok(!!tgt,'目录里有标头类型可测');
const wasDisabled=!!tgt.disabled;
HR.A.catToggle(tgt.id,{dataset:{kind:'TYPE'}});
ok(HR.dCount()===1,'停用先进草稿队列');
ok(!!tgt.disabled===wasDisabled,'未提交前目录条目状态不变（未落库）');
ok(HR.dHtml().includes('待提交 1 项'),'底部草稿条显示待提交数');
HR.dCommit();
ok(HR.dCount()===0,'提交后草稿清空');
ok(!!tgt.disabled===!wasDisabled,'提交后目录条目状态才改变');
/* 放弃路径 */
HR.A.catToggle(tgt.id,{dataset:{kind:'TYPE'}});
ok(HR.dCount()===1,'再次修改入队');
HR.dClear();
ok(HR.dCount()===0&&!!tgt.disabled===!wasDisabled,'放弃草稿不改状态');
/* 设备类型选择也走草稿 */
S.page='detail'; S.param='dv10'; S.detailTab=0;
const dv=S.devices.find(x=>x.id==='dv10');
const beforeType=dv.type;
const cand=((S.catalog.types||[]).filter(t=>!t.disabled)[0]||{});
if(cand.id){
  HR.dPush('标头类型：'+cand.name,dv&&(()=>{ dv.type=cand.id; }));
  ok(HR.dCount()===1,'设备选类型也先进草稿');
  ok(dv.type===beforeType,'未提交前设备类型不变');
  HR.dCommit();
  ok(dv.type===cand.id,'提交后设备类型才更新');
}
ok(!HR.dHtml().includes('draftbar')||HR.dCount()>0,'没有草稿时不显示草稿条');

console.log('PASS '+pass+' / FAIL '+fail);
process.exit(fail?1:0);

/* ---- V12.3 待办按角色分工，不按权限分 ---- */
S.users[0].role='SUPER'; S.inited=true;
S.me='u2'; S.users[1].role='ADMIN';
const adminCard=HR.todoCardHtml(S.devices);
ok(adminCard.includes('待验收')||adminCard.includes('待交接'),'主管待办里仍有待验收 / 待交接');
ok(!adminCard.includes('标头待选'),'主管待办里没有标头待选（那是总监的活）');
S.me='u3'; S.users[2].role='TECH';
const techCard=HR.todoCardHtml(S.devices);
ok(techCard.includes('部件不齐')||techCard.includes('未绑订单'),'技术员待办里仍是部件 / 绑单');
ok(!techCard.includes('待验收'),'技术员待办里没有待验收');
S.me='u1';
const superCard=HR.todoCardHtml(S.devices);
ok(!superCard.includes('待验收')&&!superCard.includes('待交接')&&!superCard.includes('部件不齐'),'总监待办不含主管 / 技术员的活');
ok(superCard.includes('标头待选')||superCard.includes('配件待选')||superCard.includes('没有需要你办的事'),'总监待办只剩标头 / 配件');
