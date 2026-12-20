<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<div class="wrap page"><div class="page-heading"><div><h1>让资料，也让数据说话。</h1><p>从纹样到创作，看见资料的分布与变化。</p></div><button class="source-note" data-dialog-open="sources-dialog">查阅统计来源 ↗</button></div>
  <c:if test="${signedIn and not empty insightUser}">
    <section class="insight-self" aria-labelledby="insight-self-title">
      <div class="insight-self-head"><div><span class="eyebrow">我的创作</span><h2 id="insight-self-title">只看自己的数据。</h2></div><small>仅当前账号 · 不展示他人明细</small></div>
      <div class="insight-self-grid">
        <div><span>作品</span><strong>${insightUser.works}</strong><small>件</small></div>
        <div><span>版本</span><strong>${insightUser.versions}</strong><small>个</small></div>
        <div><span>活跃天</span><strong>${insightUser.activeDays}</strong><small>天</small></div>
        <div><span>已发表</span><strong>${insightUser.published}</strong><small>件</small></div>
      </div>
    </section>
  </c:if>
  <c:if test="${not signedIn}"><p class="insight-login-note">登录后查看自己的作品量、活跃天数与发表数量。<a class="text-link" href="${base}account">登录 ↗</a></p></c:if>
  <div class="kpi-row"><div><span>可编辑图案</span><strong>${catalog.assetCount}</strong><small>枚可用纹样</small></div><div><span>实物参考照片</span><strong>${catalog.sourceImageCount}</strong><small>张实物参考</small></div><div><span>文献图样</span><strong>${catalog.documentCount}</strong><small>条文献记录</small></div><div><span>登记来源</span><strong>${catalog.sourceCount}</strong><small>项资料来源</small></div></div>
  <div class="chart-grid"><section class="chart-panel wide"><div class="chart-title"><h2>资料构成</h2><small>资料分布</small></div><div id="registry-chart" class="chart" aria-busy="true" data-ui-state="loading"><div class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在绘制图表…</span></div></div></section><section class="chart-panel"><div class="chart-title"><h2>原图素材类别</h2><small>按类别</small></div><div id="asset-category-chart" class="chart" aria-busy="true" data-ui-state="loading"><div class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在绘制图表…</span></div></div></section>
  <section class="chart-panel wide"><div class="chart-title"><h2>DNA 六维覆盖</h2><small>按维度</small></div><div id="dna-dimension-chart" class="chart" aria-busy="true" data-ui-state="loading"><div class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在绘制图表…</span></div></div></section><section class="chart-panel"><div class="chart-title"><h2>取样方式</h2><small>取样方式</small></div><div id="sample-chart" class="chart" aria-busy="true" data-ui-state="loading"><div class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在绘制图表…</span></div></div></section>
  <section class="chart-panel"><div class="chart-title"><h2>色彩记录频次</h2><small>已登记色彩</small></div><div id="color-chart" class="chart" aria-busy="true" data-ui-state="loading"><div class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在绘制图表…</span></div></div></section><section class="chart-panel wide"><div class="chart-title"><h2>类别 × DNA 完整度</h2><small>类别与维度</small></div><div id="category-dna-chart" class="chart" aria-busy="true" data-ui-state="loading"><div class="ui-loading ui-loading--inline"><span class="ui-spinner ui-spinner--sm"></span><span class="ui-loading__title">正在绘制图表…</span></div></div></section></div>
  
</div>
