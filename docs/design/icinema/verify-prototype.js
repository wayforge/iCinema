// 在 prototype.html 打开的浏览器页中执行；只检查本地演示，不运行 Android。
// chrome-devtools evaluate_script --pageId <id> --sourcePath <此文件绝对路径>
() => {
  const initial = structuredClone(state);
  const results = [];
  const assert = (condition, message) => { if (!condition) throw new Error(message); };
  const click = (selector, root = document) => {
    const el = root.querySelector(selector);
    assert(el, '缺少交互元素：' + selector);
    el.click();
  };
  const reset = () => {
    if (modal.open) closeModal();
    if (document.getElementById('episode-panel')?.open) closeEpisodePanel();
    Object.assign(state, structuredClone(initial), {
      scene:'normal', page:'home', trail:[], settings:false,
      movie:0,source:0,episode:50,width:412,fontScale:1,
      history:[0,2],cast:false,castPlaying:false,castMedia:null,episodeBrowse:{},
      resumeRecords:{0:{source:0,episode:50,position:925,completed:false},2:{source:0,episode:3,position:925,completed:false}}
    });
    render();
  };
  const test = (name, run) => {
    reset();
    try { run(); results.push({name, pass:true}); }
    catch (error) { results.push({name, pass:false, error:error.message}); }
  };
  test('删除历史后续看使用剩余记录', () => {
    go('history');
    click('[data-delete-history="0"]', app);
    click('#confirm-action', modal);
    go('home');
    assert(!app.querySelector('[data-resume="0"]'), '被删除影片仍出现在继续观看');
    assert(app.querySelector('[data-resume="2"]'), '剩余影片未进入继续观看');
  });
  test('移除任务保留缓存空间，清空才归零', () => {
    go('downloads');
    for (const id of [0,2]) {
      click('[data-task-delete="'+id+'"]', app);
      click('#confirm-action', modal);
    }
    assert(app.querySelector('.space-value').textContent.includes('1.2'), '移除任务错误地清空了容量');
    click('[data-action="clear-downloads"]', app);
    click('#confirm-action', modal);
    assert(app.querySelector('.space-value').textContent.trim().startsWith('0'), '清空后容量未归零');
  });
  test('未提交输入不会替换已提交搜索结果', () => {
    go('search');
    const input = app.querySelector('#search-input');
    input.value='夜航'; input.dispatchEvent(new Event('input',{bubbles:true}));
    app.querySelector('form').dispatchEvent(new Event('submit',{bubbles:true,cancelable:true}));
    const next = app.querySelector('#search-input');
    next.value='群山'; next.dispatchEvent(new Event('input',{bubbles:true}));
    state.theme='light'; render();
    const names=[...app.querySelectorAll('.poster-card strong')].map(el=>el.textContent);
    assert(names.length===1 && names[0]==='夜航以北', '未提交搜索已影响结果：'+names.join(','));
    assert(app.querySelector('#search-input').value==='群山', '未提交输入丢失');
  });
  test('片段预览保持竖屏且没有剧集操作', () => {
    go('clip');
    assert(!phone.classList.contains('landscape'), '片段预览被强制横屏');
    assert(!app.querySelector('[data-action="next"]'), '片段预览出现下一集');
    assert(!app.querySelector('[data-action="previous"]'), '片段预览出现上一集');
    assert(!app.textContent.includes('42:00'), '片段预览使用了虚构整集时长');
  });
  test('播放器设置可到达选源与选集', () => {
    go('player'); click('[data-action="settings"]', app);
    click('[data-action="player-sources"]', app);
    assert(modal.open && modal.textContent.includes('线路'), '选源面板不可达');
    closeModal();
    click('[data-action="player-episodes"]', app);
    assert(document.getElementById('episode-panel')?.open, '共享选集面板不可达');
  });
  test('分类取消离开保留编辑，保存更新首页', () => {
    go('categories');
    const input=app.querySelector('[data-category-switch="电影"]');
    input.checked=false; input.dispatchEvent(new Event('change',{bubbles:true}));
    click('[data-action="back"]', app);
    assert(modal.open, '未保存离开没有确认');
    click('[data-modal-close]', modal);
    assert(state.page==='categories' && !state.editing.has('电影'), '取消退出丢失编辑');
    click('[data-action="save-categories"]', app);
    go('home');
    assert(!app.querySelector('[data-category="电影"]'), '保存未更新首页分类');
  });
  test('切换收藏后键盘焦点仍留在收藏按钮', () => {
    go('detail');
    const button=app.querySelector('[data-action="favorite"]');
    button.focus();button.click();
    assert(document.activeElement===app.querySelector('[data-action="favorite"]'), '重绘丢失了按钮焦点');
  });
  test('二级页返回图标视觉框与内容左边缘对齐', () => {
    state.width=412;state.fontScale=1;go('favorite');
    const backIcon=app.querySelector('.app-head [data-action="back"] svg').getBoundingClientRect();
    const poster=app.querySelector('.media-row>.poster').getBoundingClientRect();
    assert(Math.abs(backIcon.left-poster.left)<1, '返回图标与海报相差 '+Math.round(backIcon.left-poster.left)+'px');
    const title=app.querySelector('.head-title').getBoundingClientRect();
    const frame=phone.getBoundingClientRect();
    assert(Math.abs((title.left+title.width/2)-(frame.left+frame.width/2))<1, '二级页标题没有居中');
  });
  test('详情点主体一步播放，更多独立且不写观看历史', () => {
    go('detail',0);
    const before=JSON.stringify(state.resumeRecords);
    click('[data-episode-more="51"]',app);
    assert(state.page==='detail'&&modal.open&&modal.textContent.includes('51'),'更多误播放或目标错误');
    assert(JSON.stringify(state.resumeRecords)===before,'更多改写历史');
    closeModal();click('[data-play-episode="51"]',app);
    assert(state.page==='player'&&state.episode===51,'主体未一步播放');
  });
  test('任意集下载与投屏捕获菜单目标，不切当前播放集', () => {
    go('detail',0); const original=state.episode;
    click('[data-episode-more="52"]',app);click('[data-menu="download"]',modal);
    assert(state.tasks.some(t=>t.movieId===0&&t.source===0&&t.episode===52),'下载目标错误');
    assert(state.episode===original&&state.page==='detail','下载切换了当前集');
    click('[data-episode-more="53"]',app);click('[data-menu="cast"]',modal);click('#cast-device',modal);
    assert(state.castMedia?.episode===53&&state.episode===original,'投屏未保留独立媒体目标');
  });
  test('有无历史不增减布局行，顶部播放保持真实续播目标', () => {
    go('detail',0);
    const y=app.querySelector('.synopsis-preview').getBoundingClientRect().top;
    assert(app.querySelector('.hero-play').textContent.includes('15:25'),'进度未收进播放按钮');
    state.history=[];render();
    assert(Math.abs(y-app.querySelector('.synopsis-preview').getBoundingClientRect().top)<1,'历史导致下方布局跳动');
    assert(!app.querySelector('.hero-progress'),'仍有独立进度行');
  });
  test('信息区播放入口轻量单行，长片名与大字体完整可读', () => {
    go('detail',0);
    const button=app.querySelector('.hero-play');
    assert(button.getBoundingClientRect().height<=52,'信息区仍是高大色块按钮');
    const label=button.querySelector('.play-copy>span').getBoundingClientRect();
    const progress=button.querySelector('.play-copy>small').getBoundingClientRect();
    assert(Math.abs(label.top-progress.top)<6,'续播时间仍独占第二行');
    state.history=[];render();
    assert(!app.querySelector('.hero-play').textContent.includes('从头播放'),'仍重复标注从头播放');
    const original=movies[0].name;
    try {
      movies[0].name='一部需要完整显示的很长很长的电影名称';
      state.width=360;state.fontScale=2;render();
      const title=app.querySelector('.hero-copy h1');
      assert(title.textContent===movies[0].name&&title.scrollWidth<=title.clientWidth+1,'长标题被截断或溢出');
      const action=app.querySelector('.hero-play');
      assert(action.scrollWidth<=action.clientWidth+1,'大字体播放入口溢出');
    } finally {movies[0].name=original}
  });
  test('100集详情围绕50集，最多三行', () => {
    Object.assign(state,{width:412,fontScale:1});go('detail',0);
    const ids=[...app.querySelectorAll('[data-play-episode]')].map(b=>Number(b.dataset.playEpisode));
    assert(ids.join(',')==='47,48,49,50,51,52,53,54,55','没有展示47–55：'+ids);
    assert(app.querySelector('[data-action="all-episodes"]'),'缺少全部选集');
  });
  test('紧凑数字选集单行同高，更多仍是独立48px命中区', () => {
    go('detail',0);
    for(const root of [app,document.getElementById('episode-panel')]){
      if(root!==app)click('[data-action="all-episodes"]',app);
      const current=root.querySelector('[data-play-episode="50"]');
      const normal=root.querySelector('[data-play-episode="51"]');
      const cell=current.closest('.episode-cell');
      assert(cell.getBoundingClientRect().height<=52,'数字格仍然过高');
      assert(current.getBoundingClientRect().height===normal.getBoundingClientRect().height,'状态标记撑高当前集');
      assert(!cell.querySelector('small'),'仍为状态预留第二行');
      const more=cell.querySelector('[data-episode-more]'),a=current.getBoundingClientRect(),b=more.getBoundingClientRect();
      assert(a.width>=48&&a.height>=48&&b.width>=48&&b.height>=48,'紧凑布局缩小了触控区');
      assert(a.right<=b.left,'主体与更多重叠');
      assert(root.textContent.includes('上次观看'),'紧凑后丢失历史状态说明');
    }
  });
  test('紧凑长名仍完整换行且不会撑出横向滚动', () => {
    state.width=360;state.fontScale=2;go('detail',4);
    const main=app.querySelector('[data-play-episode]');
    assert(main.textContent.includes('黄昏里的来信与城市漫游特别篇'),'长标题被截断');
    assert(main.scrollWidth<=main.clientWidth+1,'长标题横向溢出');
    assert(getComputedStyle(main.querySelector('strong')).whiteSpace!=='nowrap','长标题被禁止换行');
  });
  test('少量全部展示，单集和长标题为信息行', () => {
    go('detail',1);
    assert(app.querySelectorAll('[data-play-episode]').length===1,'单集数量错误');
    assert(!app.querySelector('[data-action="all-episodes"]'),'单集多余全集入口');
    go('detail',2);
    assert(app.querySelectorAll('[data-play-episode]').length===6,'少量未完整展示');
    go('detail',4);
    assert(app.querySelector('.episode-grid.is-list'),'长标题未用单列');
    assert(app.querySelectorAll('[data-play-episode]').length<=3,'长标题超过三行');
  });
  test('完成记录用下一有效集，无历史从首集开始', () => {
    state.resumeRecords[0].completed=true;go('detail',0);
    assert(app.querySelector('.hero-play').textContent.includes('51'),'完成50未指向51');
    state.resumeRecords[0].episode=100;render();
    assert(app.querySelector('.hero-play').textContent.includes('100'),'已完末集错误循环');
    state.history=[];render();
    assert(app.querySelector('[data-play-episode="1"]'),'无历史未从首集开始');
  });
  test('详情无切源UI，零源禁用播放', () => {
    go('detail',0);assert(!app.querySelector('[data-action="detail-sources"]'),'仍有详情切源');
    state.playbackSources[0]=[];render();
    assert(app.querySelector('.hero-play')?.disabled,'零源没有禁用播放');
    assert(!app.querySelector('[data-play-episode]'),'零源仍有可点剧集');
  });
  test('全集首次可见续看目标，末集浏览关闭重开保留', () => {
    go('detail',0);click('[data-action="all-episodes"]',app);
    const panel=document.getElementById('episode-panel');
    assert(panel?.open,'全集面板没有打开');
    const r=panel.querySelector('[data-play-episode="50"]').getBoundingClientRect();
    const view=panel.querySelector('.episode-panel-scroll').getBoundingClientRect();
    assert(r.top>=view.top-1&&r.bottom<=view.bottom+1,'50没有进入可视区');
    click('[data-jump="last"]',panel);click('[data-panel-close]',panel);
    click('[data-action="all-episodes"]',app);
    assert(panel.querySelector('[data-play-episode="100"]'),'重开丢失末集浏览范围');
  });
  test('面板更多取消保持浏览、焦点、实际电视媒体', () => {
    go('detail',0);state.cast=true;state.castMedia={movie:0,source:0,episode:50};
    click('[data-action="all-episodes"]',app);
    const panel=document.getElementById('episode-panel');click('[data-jump="last"]',panel);
    const b=panel.querySelector('[data-episode-more="100"]');b.focus();b.click();
    click('[data-modal-close]',modal);
    assert(panel.open&&document.activeElement===b,'关闭菜单未回面板触发点');
    assert(state.castMedia.episode===50&&state.episode===50,'浏览改变实际媒体');
    click('[data-panel-close]',panel);
    assert(document.activeElement===app.querySelector('[data-action="all-episodes"]'),'经过更多菜单后丢失原全集入口焦点');
  });
  test('浏览上下文移除后延迟close事件不会写入已销毁状态', () => {
    go('detail',0);click('[data-action="all-episodes"]',app);closeEpisodePanel();
    state.episodeBrowse={};
    let error=null;try{saveEpisodeBrowse()}catch(e){error=e}
    assert(!error,'关闭事件使用已销毁浏览状态：'+error?.message);
  });
  test('播放器切源不沿用旧源同数字集号和进度', () => {
    go('player');Object.assign(state,{source:0,episode:3,position:925});render();
    click('[data-action="settings"]',app);click('[data-action="player-sources"]',app);
    click('[data-modal-source="1"]',modal);
    assert(state.source===1&&state.episode===1&&state.position===0,'新源误用旧源剧集或进度');
  });
  test('全集投屏成功重绘后关闭恢复到有效入口', () => {
    go('detail',0);click('[data-action="all-episodes"]',app);
    const panel=document.getElementById('episode-panel');click('[data-jump="last"]',panel);
    click('[data-episode-more="100"]',panel);click('[data-menu="cast"]',modal);click('#cast-device',modal);
    assert(state.castMedia?.episode===100,'投屏目标不正确');
    click('[data-panel-close]',panel);
    assert(document.activeElement===app.querySelector('[data-action="all-episodes"]'),'重绘后焦点丢失');
  });
  test('本机与电视暂停状态互不影响', () => {
    go('detail',0);state.playing=true;
    click('[data-episode-more="52"]',app);click('[data-menu="cast"]',modal);click('#cast-device',modal);
    click('[data-action="cast-pause"]',app);
    assert(state.playing&&state.castPlaying===false,'暂停电视改变本机播放状态');
    click('[data-play-episode="51"]',app);click('[data-action="play-pause"]',app);
    assert(state.playing===false&&state.castPlaying===false,'本机暂停影响电视');
    state.castPlaying=true;click('[data-action="play-pause"]',app);
    assert(state.playing&&state.castPlaying,'本机播放影响电视');
  });
  test('播放器直接选集共用面板，同集不重置进度，其他集一步切换', () => {
    go('player');state.episode=50;state.position=925;render();
    click('[data-action="player-episodes"]',app);
    const panel=document.getElementById('episode-panel');
    assert(panel.open,'播放器直接入口不可达');
    click('[data-play-episode="50"]',panel);
    assert(!panel.open&&state.position===925,'重复当前集重置进度');
    click('[data-action="player-episodes"]',app);click('[data-play-episode="51"]',panel);
    assert(state.page==='player'&&state.episode===51&&state.position===0&&!panel.open,'播放器没有一步切集并收起');
  });
  test('稀疏剧集菜单使用原身份不重新编号', () => {
    Object.assign(state,{movie:0,source:1,episode:7});go('detail');
    const ids=[...app.querySelectorAll('[data-play-episode]')].map(b=>b.dataset.playEpisode);
    assert(ids.join(',')==='1,3,4,7,9,12','原身份丢失');
    click('[data-episode-more="7"]',app);click('[data-menu="download"]',modal);
    assert(state.tasks.some(t=>t.source===1&&t.episode===7),'稀疏index下载错误');
  });
  test('大字体面板末集主体和更多均可达，返回触发点', () => {
    Object.assign(state,{width:360,fontScale:2});go('detail',0);
    const trigger=app.querySelector('[data-action="all-episodes"]');trigger.focus();trigger.click();
    const panel=document.getElementById('episode-panel');click('[data-jump="last"]',panel);
    for(const selector of ['[data-play-episode="100"]','[data-episode-more="100"]']){
      const b=panel.querySelector(selector),r=b.getBoundingClientRect();
      const view=panel.querySelector('.episode-panel-scroll').getBoundingClientRect();
      assert(r.top>=view.top-1&&r.bottom<=view.bottom+1,'末集操作被遮挡');
      assert(r.width>=48&&r.height>=48,'独立命中区不足48');
    }
    click('[data-panel-close]',panel);assert(document.activeElement===trigger,'面板关闭未返回触发点');
  });
  let panelCases=0;
  test('共享面板36种窗口主题字号组合可操作末集', () => {
    for(const theme of ['light','dark'])for(const width of [360,412,768])
    for(const fontScale of [1,1.3,2])for(const page of ['detail','player']){
      Object.assign(state,{theme,width,fontScale});go(page,0);
      click(page==='detail'?'[data-action="all-episodes"]':'[data-action="player-episodes"]',app);
      const panel=document.getElementById('episode-panel');click('[data-jump="last"]',panel);
      const scroll=panel.querySelector('.episode-panel-scroll'),view=scroll.getBoundingClientRect();
      assert(scroll.scrollWidth<=scroll.clientWidth+1,'面板横向溢出');
      for(const selector of ['[data-play-episode="100"]','[data-episode-more="100"]']){
        const r=panel.querySelector(selector).getBoundingClientRect();
        assert(r.top>=view.top-1&&r.bottom<=view.bottom+1,'末集动作不完整可见');
      }
      closeEpisodePanel();panelCases++;
    }
  });
  test('全部界面和状态均可渲染且无页面横向溢出', () => {
    for (const [page] of screens) {
      for (const scene of ['normal','offline','empty','loading','error']) {
        state.scene=scene; state.page=page; state.settings=false; render();
        assert(app.textContent.trim().length>0, page+'/'+scene+' 无内容');
        const content=app.querySelector('.app-scroll');
        if(content) assert(content.scrollWidth<=content.clientWidth+1,page+'/'+scene+' 横向溢出');
      }
    }
  });
  let matrixCases=0;
  test('日夜、三档宽度与字号的990种布局没有横向溢出', () => {
    for (const theme of ['light','dark']) for (const width of [360,412,768])
    for (const fontScale of [1,1.3,2]) for (const [page] of screens)
    for (const scene of ['normal','offline','empty','loading','error']) {
      Object.assign(state,{theme,width,fontScale,page,scene,settings:false});
      render();matrixCases++;
      for (const el of app.querySelectorAll('.app-scroll,.app-head,.app-nav,.player-top,.player-bottom')) {
        assert(el.scrollWidth<=el.clientWidth+1,
          [theme,width,fontScale,page,scene,el.className].join('/')+' 横向溢出');
      }
    }
  });
  Object.assign(state, initial);
  if(document.getElementById('episode-panel')?.open)closeEpisodePanel();
  if(modal.open) closeModal();
  render();
  clearTimeout(toastTimer);
  document.getElementById('toast').hidden=true;
  return {passed:results.filter(r=>r.pass).length,failed:results.filter(r=>!r.pass).length,matrixCases,panelCases,results};
}
