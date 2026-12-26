<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<div class="studio-page studio-v2">
  <div class="studio-top"><a class="studio-back" href="${base}works" aria-label="返回我的作品">←</a><div><h1>数字共创工坊</h1><label class="design-name"><span>作品名称</span><input id="work-title" value="我的青绣创作" maxlength="60" aria-label="作品名称"></label><span id="draft-state">草稿</span></div><div class="studio-actions"><button class="text-link studio-clear" type="button" data-clear-design>清空</button><button class="text-link" id="studio-print-open">打印纸模</button><button class="text-link" id="studio-ai-open">AI 协作</button><button class="text-link" id="save-copy">另存副本</button><button class="btn secondary" id="export-design">导出作品</button><button class="btn primary" id="save-design">保存版本</button></div></div>
<div class="studio-layout">
    <aside class="material-panel" data-studio-panel="materials"><button class="studio-sheet-close" type="button" data-sheet-close>收起</button><div class="panel-title">图案素材<span>${catalog.workbenchAssetCount} 枚 AI 提取重绘</span></div><div class="material-list">
      <c:forEach items="${catalog.workbenchAssets}" var="entry"><button class="material" draggable="true" data-add-asset="${entry.asset}" aria-label="添加<c:out value='${entry.name}'/> AI 提取重绘"><span><img src="${base}${entry.displayImage}" alt="<c:out value='${entry.name}'/> AI 提取重绘" loading="lazy" decoding="async"></span><strong><c:out value="${entry.name}"/></strong><small><c:out value="${entry.category}"/> · AI 重绘</small></button></c:forEach>
      <c:if test="${catalog.workbenchAssetCount eq 0}"><div class="material-empty"><strong>等待 AI 提取重绘核验</strong><a class="text-link" href="${base}embroidery-review">查看刺绣图案对照 ↗</a></div></c:if>
    </div><p class="material-origin">工作台只使用当前 AI 提取重绘版本。<button class="text-link" id="studio-sources" data-dialog-open="sources-dialog">查阅资料与使用范围</button></p></aside>
    <section class="canvas-panel">
      <div class="canvas-toolbar"><div><button class="tool-btn" id="undo-design" aria-label="撤销" disabled>↶</button><button class="tool-btn" id="redo-design" aria-label="重做" disabled>↷</button></div><div class="preview-tabs" role="group" aria-label="画布预览模式"><button data-mode="flat" class="selected" aria-pressed="true">平面编辑</button><button data-mode="3d" aria-pressed="false">3D 预览</button></div><button class="tool-btn" id="select-canvas">画布设置</button></div>
<p id="studio-archive-notice" class="studio-archive-notice" hidden>旧稿中的图案已单独保留。</p>
      <div class="canvas-ground"><div id="studio-canvas" class="studio-canvas is-loading" aria-busy="true"><div class="canvas-preparing ui-loading ui-loading--dark" role="status" aria-live="polite"><svg class="stitch-loader" viewBox="0 0 84 84" aria-hidden="true" focusable="false"><path class="stitch-loader-clamp" d="M37 8h10M39 4v6M45 4v6"/><circle class="stitch-loader-hoop" cx="42" cy="42" r="33"/><circle class="stitch-loader-ring" cx="42" cy="42" r="25" pathLength="100"/><circle class="stitch-loader-knot" cx="42" cy="42" r="2.6"/></svg><strong class="ui-loading__title" data-canvas-loading-text>正在准备画布…</strong><small class="ui-loading__detail"></small></div></div><span id="canvas-hint" class="canvas-hint"></span></div>
<div class="canvas-status"><span id="object-status">草稿</span><button class="text-link" id="export-json">导出设计文件</button></div>
      <div id="studio-ai-offer" class="studio-ai-offer" hidden>
        <div><span>AI 提案待确认</span><strong id="studio-ai-offer-text"></strong></div>
        <div class="studio-ai-offer-actions"><button class="btn primary" type="button" id="studio-ai-offer-apply">应用到画布</button><button class="text-link" type="button" id="studio-ai-offer-dismiss">放弃</button></div>
      </div>
</section>
    <aside class="properties-panel" data-studio-panel="settings"><button class="studio-sheet-close" type="button" data-sheet-close>收起</button>
      <div id="canvas-settings-host"><section class="canvas-settings"><div class="panel-title">画布设置<span>画布</span></div><div class="property-group"><label class="canvas-size-label" for="canvas-size">画布尺寸</label><select id="canvas-size"><option value="600">600 × 600</option><option value="900">900 × 900</option><option value="1200">1200 × 1200</option></select><h2>布面底色</h2><div class="background-list"><button data-cloth="#182E43" style="--swatch:#182E43" aria-label="靛青画布">靛青</button><button data-cloth="#F7F5EF" style="--swatch:#F7F5EF" aria-label="纸白画布">纸白</button><button data-cloth="#244C49" style="--swatch:#244C49" aria-label="松绿画布">松绿</button></div></div></section></div>
      <div class="panel-title">图案属性<span id="selected-motif">未选中图案</span></div><p id="motif-selection-help" class="selection-help"></p>
      <div class="property-group object-actions"><button data-object-action="duplicate" disabled>复制</button><button data-object-action="front" disabled>置顶</button><button data-object-action="back" disabled>置底</button><button data-object-action="remove" disabled>移除</button></div>
<div class="property-group"><h2>变换所选图案</h2><div class="position-fields"><label>中心 X<input type="number" data-position="left" min="-300" max="1200" step="1" disabled></label><label>中心 Y<input type="number" data-position="top" min="-300" max="1200" step="1" disabled></label></div><label class="range-label" for="object-rotation">旋转<output data-object-value="rotation">0°</output></label><input id="object-rotation" data-transform="rotation" type="range" min="0" max="360" step="1" disabled><label class="range-label" for="object-width">图案宽度<output data-object-value="width">360 px</output></label><input id="object-width" data-transform="width" type="range" min="20" max="1000" step="5" disabled><div class="mirror-row"><button class="btn secondary" data-object-flip="x" aria-pressed="false" disabled>水平镜像</button><button class="btn secondary" data-object-flip="y" aria-pressed="false" disabled>垂直镜像</button></div></div>
<div class="property-group"><h2>辅助排布</h2><div class="arrange-launchers"><button data-arrange="ring" disabled><strong>环绕排布</strong><small>数量与间距 · 先预览</small></button><button data-arrange="grid" disabled><strong>行列排布</strong><small>行列与间距 · 先预览</small></button></div></div>
<div class="property-group"><h2>图案图层<span id="layer-count">0</span></h2><div id="motif-layers" class="motif-layers"><p class="field-help">从左侧添加第一枚图案。</p></div></div>
<div class="studio-history"><a class="text-link" href="${base}works">作品与历史版本 ↗</a></div>
</aside>
  <aside class="studio-canvas-sheet" data-studio-panel="canvas">
    <button class="studio-sheet-close" type="button" data-sheet-close>收起</button>
    <div id="studio-canvas-sheet-content"></div>
  </aside>
  <div class="studio-sheet-backdrop" id="studio-sheet-backdrop" hidden></div>
  </div>
</div>
<nav class="studio-mobile-dock" aria-label="工坊工具">
  <button type="button" data-studio-sheet="materials"><span>素材</span><small>有据图案</small></button>
  <button type="button" data-studio-sheet="canvas"><span>画布</span><small>画布设置</small></button>
  <button type="button" data-studio-sheet="layers"><span>图层</span><small>图层排布</small></button>
  <button type="button" data-clear-design><span>清空</span><small>可撤销</small></button>
  <button type="button" data-studio-print><span>打印</span><small>纸模</small></button>
  <button type="button" data-studio-ai><span>AI</span><small>协作</small></button>
</nav>
<dialog id="clear-design-dialog" class="detail-dialog clear-design-dialog" aria-labelledby="clear-design-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>作品</span><h2 id="clear-design-title">清空当前作品？</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭清空确认">×</button></header>
    <div class="detail-body">
      <p class="clear-design-copy">画面中的全部图案、作品名和底色会恢复为初始状态。清空后仍可用撤销恢复，保存前不会覆盖服务器版本。</p>
      <div class="clear-design-actions"><button class="btn secondary" type="button" data-dialog-close>取消</button><button class="btn primary danger" type="button" id="clear-design-confirm">确认清空</button></div>
    </div>
  </div>
</dialog>
<dialog id="studio-ai-dialog" class="detail-dialog studio-ai-dialog" aria-labelledby="studio-ai-title">
  <div class="detail-shell">
    <header class="detail-header"><div><span>AI 协作</span><h2 id="studio-ai-title">一起把这幅绣样想清楚</h2></div><button class="dialog-close" data-dialog-close aria-label="关闭 AI 协作">×</button><button class="studio-sheet-close studio-ai-close" type="button" data-ai-sheet-close>收起</button></header>
    <div class="detail-body">
      <p id="studio-ai-context" class="field-help"></p>
      <div class="studio-ai-chips" aria-label="快捷问题">
        <button type="button" data-ai-prompt="帮我用已核验的花卉素材生成一个方形构图提案，保留现有图案。">生成构图提案</button><button type="button" data-ai-prompt="给这幅作品三条构图建议，保持现有图层。">构图建议</button>
        <button type="button" data-ai-prompt="根据当前底色和图案，给出一组更协调的配色方向。">配色方向</button>
        <button type="button" data-ai-prompt="用一段适合作品说明的文字，讲清楚这件创作的来源与当代改动。">作品说明</button>
      </div>
      <form id="studio-ai-form">
        <label class="sr-only" for="studio-ai-question">向 AI 提问</label>
        <textarea id="studio-ai-question" maxlength="420" rows="3" placeholder="例如：这枚团花适合放在画面中心，还是偏左？"></textarea>
        <div class="studio-ai-actions"><button class="btn primary" type="submit" id="studio-ai-ask">询问建议</button><button class="btn secondary" type="button" id="studio-ai-cancel" hidden>取消</button></div>
      </form>
      <p id="studio-ai-status" class="field-help" role="status"></p>
      <div id="studio-ai-result" class="agent-result studio-ai-result"></div>
      <aside id="studio-ai-process" class="studio-ai-process" hidden aria-live="polite" aria-label="Agent 过程">
        <div class="studio-ai-process-head"><span>Agent 过程</span><button type="button" id="studio-ai-process-toggle" aria-label="收起过程">收起</button></div>
        <p id="studio-ai-process-step" class="studio-ai-process-step"></p>
        <ol id="studio-ai-process-list" class="studio-ai-process-list"></ol>
      </aside>
    </div>
  </div>
</dialog>
<button class="studio-ai-orb" id="studio-ai-orb" type="button" aria-controls="studio-ai-dialog" aria-expanded="false" aria-label="打开 AI 协作" title="打开 AI 协作">
  <img src="${base}assets/images/brand/qingxiu-mark.png" alt="" width="28" height="28">
</button>
