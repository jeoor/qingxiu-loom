<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<div class="wrap page about-page">
  <div class="eyebrow">关于 · 资料与图像</div>
  <div class="page-heading"><div><h1>每一张图，<span class="hand-mark" data-rough="underline">都有来处</span>。</h1><p>站内图像来自可追溯的研究资料；原件、提取素材和 AI 辅助展示复绘分开记录。</p></div></div>

  <section class="about-intro">
    <p>这里记录站内图像的出处与使用许可。</p>
    <dl class="detail-facts">
      <div><dt>可编辑素材</dt><dd>${catalog.assetCount} 枚</dd></div>
      <div><dt>研究图版</dt><dd>${catalog.plateCount} 张</dd></div>
      <div><dt>资料底本</dt><dd>${catalog.sourceCount} 项</dd></div>
    </dl>
  </section>

  <section class="about-section">
    <div class="section-heading"><div><h2>资料底本</h2><p>文字、图版与图像使用条件以对应来源为准。</p></div></div>
    <div class="source-table-wrap"><table class="source-table">
      <thead><tr><th>编号</th><th>文献 / 页面</th><th>用途</th><th>使用许可</th></tr></thead>
      <tbody><c:forEach items="${catalog.sources}" var="source">
        <tr>
          <td><c:out value="${source.id}"/></td>
          <td><a href="<c:out value='${source.url}'/>" target="_blank" rel="noopener noreferrer"><c:out value="${source.title}"/></a><br><small><c:out value="${source.publisher}"/></small></td>
          <td><c:out value="${source.locator}"/></td>
          <td><c:out value="${source.license}"/></td>
        </tr>
      </c:forEach></tbody>
    </table></div>
  </section>

  <section class="about-section">
    <div class="section-heading"><div><h2>可编辑素材：${catalog.assetCount} 枚</h2><p>每枚素材保留图号、页码、原件对应关系和来源编号。</p></div></div>
    <div class="source-table-wrap"><table class="source-table">
      <thead><tr><th>素材</th><th>类别</th><th>取样方式</th><th>来源</th><th>展示状态</th></tr></thead>
      <tbody><c:forEach items="${catalog.assets}" var="entry">
        <tr>
          <td><a href="${base}patterns/${entry.id}"><c:out value="${entry.name}"/></a></td>
          <td><c:out value="${entry.category}"/></td>
          <td><c:out value="${entry.sampleLabel}"/></td>
          <td><c:out value="${entry.sourceIds[0]}"/></td>
          <td><c:choose><c:when test="${entry.hasRedraw}">原图提取 + AI 辅助展示复绘</c:when><c:otherwise>原图提取 / 取样</c:otherwise></c:choose></td>
        </tr>
      </c:forEach></tbody>
    </table></div>
  </section>

  <section class="about-section">
    <div class="section-heading"><div><h2>研究图版：${catalog.plateCount} 张</h2><p>图版只作资料浏览，不自动成为可编辑纹样。</p></div></div>
    <div class="source-table-wrap"><table class="source-table">
      <thead><tr><th>图版</th><th>书页</th><th>摄影</th><th>许可</th></tr></thead>
      <tbody><c:forEach items="${catalog.plates}" var="plate">
        <tr>
          <td><a href="${base}plates/${plate.id}">FIGURE ${plate.figure} · <c:out value="${plate.title}"/></a></td>
          <td>${plate.printedPage}</td>
          <td><c:out value="${plate.photographer}"/></td>
          <td><c:out value="${plate.license}"/></td>
        </tr>
      </c:forEach></tbody>
    </table></div>
  </section>

  <section class="about-section">
    <div class="section-heading"><div><h2>展示图、抠图与复绘</h2><p>这些是原件的数字派生版本，不是独立的传统纹样来源。</p></div></div>
    <dl class="detail-facts about-derivatives">
      <div><dt>展示图 gallery</dt><dd>${catalog.assetCount} 张，来自 ${catalog.assetCount} 枚素材的展示版本</dd></div>
      <div><dt>工坊素材 AI 提取重绘</dt><dd>${catalog.workbenchAssetCount} 张；全部可用于数字共创工作台</dd></div>
      <div><dt>图版缩略图 thumbs</dt><dd>58 张，对应 ${catalog.plateCount} 张研究图版</dd></div>
      <div><dt>AI 提取 / 展示复绘</dt><dd>${catalog.assetCount} 张创作素材使用当前 AI 提取重绘；${catalog.originalAssetCount} 张保留原图局部对照，${catalog.aiExtractionCount} 张由研究图版提取。AI 图像不是新纹样，也不替代历史原件</dd></div>
      <div><dt>完整原件照片</dt><dd>2 张，仅用于来源核对</dd></div>
    </dl>
  </section>

  <section class="about-section">
    <div class="section-heading"><div><h2>界面图标</h2><p>3 个静态 SVG 图标来自 Lucide，按 ISC 许可保留。</p></div></div>
    <p class="about-note">图像来源与许可说明均保留在项目档案中。</p>
  </section>

  <section class="about-section" id="code-sources">
    <div class="section-heading"><div><h2>代码与依赖来源</h2><p>页面、服务和第三方库逐项登记；本地 vendor 目录保留许可原文。</p></div></div>
    <div class="source-table-wrap"><table class="source-table about-code-table">
      <thead><tr><th>名称</th><th>版本</th><th>用途</th><th>许可</th><th>来源 / 许可原文</th></tr></thead>
      <tbody>
        <tr><td>青绣知作 · Java / JSP / 原生 JS / CSS</td><td>当前仓库</td><td>页面、服务、编辑器和数据可视化</td><td>项目自有代码；未授权第三方再分发</td><td>本仓库</td></tr>
        <tr><td>Gson</td><td>2.13.2</td><td>JSON 解析与 API 输出</td><td>Apache-2.0</td><td><a href="https://github.com/google/gson" target="_blank" rel="noopener noreferrer">google/gson ↗</a></td></tr>
        <tr><td>MySQL Connector/J</td><td>9.5.0</td><td>JDBC 驱动</td><td>GPL-2.0 + FOSS Exception</td><td><a href="https://dev.mysql.com/doc/connector-j/en/" target="_blank" rel="noopener noreferrer">MySQL Connector/J ↗</a></td></tr>
        <tr><td>HikariCP</td><td>5.1.0</td><td>JDBC 连接池</td><td>Apache-2.0</td><td><a href="https://github.com/brettwooldridge/HikariCP" target="_blank" rel="noopener noreferrer">brettwooldridge/HikariCP ↗</a></td></tr>
        <tr><td>SLF4J API / NOP</td><td>2.0.16</td><td>日志门面</td><td>MIT</td><td><a href="https://www.slf4j.org/" target="_blank" rel="noopener noreferrer">slf4j.org ↗</a></td></tr>
        <tr><td>Jakarta Tags (JSTL) / API</td><td>3.0.1 / 3.0.2</td><td>JSP 标签与表达式</td><td>EPL-2.0 / GPL-2.0 + CPE</td><td><a href="https://jakarta.ee/specifications/tags/3.0/" target="_blank" rel="noopener noreferrer">Jakarta Tags ↗</a></td></tr>
        <tr><td>Fabric.js</td><td>vendored</td><td>工坊画布与对象编辑</td><td>MIT</td><td><a href="${base}assets/vendor/fabric/LICENSE">本地许可 ↗</a></td></tr>
        <tr><td>Apache ECharts</td><td>vendored</td><td>洞察图表与 DNA 雷达</td><td>Apache-2.0</td><td><a href="${base}assets/vendor/ECHARTS-LICENSE.txt">本地许可 ↗</a></td></tr>
        <tr><td>Three.js / OrbitControls</td><td>vendored</td><td>工坊 3D 预览</td><td>MIT</td><td><a href="${base}assets/vendor/three/LICENSE">本地许可 ↗</a></td></tr>
        <tr><td>GSAP / ScrollTrigger</td><td>3.13.0</td><td>首页绣线滚动与视差</td><td>GreenSock Standard License</td><td><a href="${base}assets/vendor/gsap/LICENSE.txt">本地许可 ↗</a></td></tr>
        <tr><td>PhotoSwipe</td><td>5.4.4</td><td>绣片高清放大</td><td>MIT</td><td><a href="${base}assets/vendor/photoswipe/LICENSE">本地许可 ↗</a></td></tr>
        <tr><td>Rough Notation</td><td>vendored</td><td>朱砂手绘批注</td><td>MIT</td><td><a href="${base}assets/vendor/rough-notation/LICENSE">本地许可 ↗</a></td></tr>
        <tr><td>Lenis</td><td>1.3.11</td><td>平滑滚动；当前未加载，源码保留</td><td>MIT</td><td><a href="${base}assets/vendor/lenis/LICENSE">本地许可 ↗</a></td></tr>
        <tr><td>Lucide 静态 SVG</td><td>0.468.0</td><td>界面与空状态图标</td><td>ISC</td><td><a href="${base}assets/vendor/LUCIDE-LICENSE.txt">本地许可 ↗</a></td></tr>
        <tr><td>JDK</td><td>17</td><td>Java 运行时</td><td>GPL-2.0 + CPE</td><td><a href="https://openjdk.org/" target="_blank" rel="noopener noreferrer">OpenJDK ↗</a></td></tr>
        <tr><td>Apache Tomcat</td><td>10.1.57</td><td>Servlet/JSP 容器；不随 WAR 分发</td><td>Apache-2.0</td><td><a href="https://tomcat.apache.org/" target="_blank" rel="noopener noreferrer">Tomcat ↗</a></td></tr>
        <tr><td>MySQL</td><td>8.4</td><td>业务数据库；不随 WAR 分发</td><td>GPL-2.0</td><td><a href="https://www.mysql.com/" target="_blank" rel="noopener noreferrer">MySQL ↗</a></td></tr>
        <tr><td>Nginx</td><td>1.28</td><td>HTTPS、静态资源与反向代理</td><td>BSD-2-Clause</td><td><a href="https://nginx.org/" target="_blank" rel="noopener noreferrer">nginx ↗</a></td></tr>
        <tr><td>Node.js / Pi Agent</td><td>22.x / 1.8.0</td><td>独立 AI 运行时；不随 WAR 分发</td><td>按上游包许可</td><td><a href="https://www.npmjs.com/package/@earendil-works/pi-coding-agent" target="_blank" rel="noopener noreferrer">Pi 包 ↗</a></td></tr>
        <tr><td>DeepSeek API</td><td>外部服务</td><td>文本 Agent；不随项目分发</td><td>服务条款</td><td><a href="https://www.deepseek.com/" target="_blank" rel="noopener noreferrer">DeepSeek ↗</a></td></tr>
      </tbody>
    </table></div>
    <p class="about-note">直接依赖与运行库如上；传递依赖以对应发行包的 POM/上游声明为准。没有列出的第三方代码不进入本项目。图片来源、授权和 AI 派生图另见上方章节。</p>
    <p class="about-note">AI 对话正文与滚动摘要使用 JDK 自带 AES-256-GCM 加密后入库；密钥只在服务器环境变量中，浏览器不持久化聊天记录。上下文压缩参考 LangChain 摘要缓冲、MemGPT/Letta、LLMLingua 与 Selective Context 的公开思路，本项目为独立 Java 实现，未复制其源码。</p>
  </section>

</div>
