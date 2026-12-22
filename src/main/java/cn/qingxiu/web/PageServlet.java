package cn.qingxiu.web;

import cn.qingxiu.service.CatalogService;
import cn.qingxiu.service.CommunityService;
import cn.qingxiu.service.AdminService;
import cn.qingxiu.service.AccountStats;
import cn.qingxiu.service.CreationCalendar;
import cn.qingxiu.service.WorkService;
import cn.qingxiu.service.AuthService;
import cn.qingxiu.service.ProfileService;
import cn.qingxiu.config.AppConfig;
import cn.qingxiu.service.Db;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.*;

/** Server-rendered business pages; the requested path can never select an arbitrary JSP. */
public final class PageServlet extends HttpServlet {
    private static final Map<String,String> PAGES=map("/home","home","/catalog","catalog","/studio","studio","/works","works","/insights","insights","/assistant","assistant","/recognize","recognize","/account","account","/community","community","/about","about","/privacy","privacy","/admin","admin");
    private static final Map<String,String> TITLES=map("home","数字展厅","catalog","纹样图鉴","pattern","纹样档案","plate","原始图版","studio","共创工坊","works","我的作品","insights","数据洞察","assistant","AI 工作台","recognize","纹样识图","account","个人中心","community","共创展厅","about","关于与来源","privacy","隐私说明","admin","站长管理");

    private static Map<String,String> map(String... values) {
        Map<String,String> result = new HashMap<>();
        for (int i = 0; i + 1 < values.length; i += 2) result.put(values[i], values[i + 1]);
        return Map.copyOf(result);
    }

    @Override protected void doGet(HttpServletRequest request,HttpServletResponse response) throws ServletException,IOException {
        String route=request.getServletPath();
        String page=PAGES.get(route);
        CatalogService catalog=ApplicationData.catalog(getServletContext());
        if(route.equals("/plates")){
            String id=Objects.toString(request.getPathInfo(),"").replaceFirst("^/","");
            Optional<CatalogService.Plate> plate=catalog.findPlate(id);
            if(plate.isEmpty()){response.sendError(404);return;}
            page="plate";request.setAttribute("plate",plate.get());request.setAttribute("plateAssets",catalog.assetsForPlate(plate.get()));
        }
        if(route.equals("/patterns")){
            String id=Objects.toString(request.getPathInfo(),"").replaceFirst("^/","");
            if(!id.matches("[A-Za-z0-9_-]{1,80}")){response.sendError(404);return;}
            Optional<CatalogService.Entry> entry=catalog.find(id);
            if(entry.isEmpty() && id.matches("\\d{1,18}") && AppConfig.databaseEnabled()){
                try(Connection con=Db.connection(); PreparedStatement ps=con.prepareStatement("SELECT asset_key FROM pattern WHERE id=? AND deleted_at IS NULL AND review_status='APPROVED' LIMIT 1")){
                    ps.setLong(1,Long.parseLong(id));
                    try(ResultSet rs=ps.executeQuery()){
                        if(rs.next() && rs.getString(1).matches("[A-Za-z0-9_-]{1,80}")){
                            response.sendRedirect(request.getContextPath()+"/patterns/"+rs.getString(1));return;
                        }
                    }
                }catch(java.sql.SQLException ignored){}
            }
            if(entry.isEmpty()){response.sendError(404);return;}
            page="pattern";request.setAttribute("entry",entry.get());request.setAttribute("entrySources",catalog.sourcesFor(entry.get()));
        }
        if(page==null){response.sendError(404);return;}
        var httpSession=request.getSession(false);
        Object authId=httpSession==null?null:httpSession.getAttribute("authUserId");
        boolean signedIn=authId instanceof Long;
        String viewerName=signedIn?Objects.toString(httpSession.getAttribute("authDisplayName"),"").strip():"";
        String avatarKey=signedIn?Objects.toString(httpSession.getAttribute("authAvatarKey"),"").strip():"";
        if(signedIn&&avatarKey.isBlank()){
            try{
                ProfileService.Profile profile=ProfileService.get((Long)authId);
                viewerName=profile.displayName();
                avatarKey=profile.avatarKey()==null?"":profile.avatarKey();
                httpSession.setAttribute("authDisplayName",viewerName);
                if(!avatarKey.isBlank())httpSession.setAttribute("authAvatarKey",avatarKey);
            }catch(ProfileService.ProfileException ignored){}
        }
        if(viewerName.isBlank())viewerName=signedIn?"青绣创作者":"访客创作者";
        String viewerAvatarKey=avatarKey;
        request.setAttribute("signedIn",signedIn);
        request.setAttribute("viewerName",viewerName);
        request.setAttribute("viewerInitial",viewerName.substring(0,1));
        request.setAttribute("viewerAvatarUrl",viewerAvatarKey.isBlank()?"":request.getContextPath()+"/avatar/"+viewerAvatarKey);
        request.setAttribute("viewerUsername",signedIn?Objects.toString(httpSession.getAttribute("authUsername"),""):"");
        if(page.equals("insights")&&signedIn){
            try{
                @SuppressWarnings("unchecked") List<Map<String,Object>> works=(List<Map<String,Object>>)WorkService.list((Long)authId).get("items");
                Map<String,String> categoryByAsset=new LinkedHashMap<>();
                catalog.getAssets().forEach(entry->categoryByAsset.put(entry.getAsset(),entry.getCategory()));
                Map<String,Object> stats=AccountStats.build(works,categoryByAsset,LocalDate.now());
                Map<String,Object> calendar=CreationCalendar.build(works,LocalDate.now());
                @SuppressWarnings("unchecked") List<Map<String,Object>> days=(List<Map<String,Object>>)calendar.get("days");
                int activeDays=0;
                for(Map<String,Object> day:days){if(((Number)day.getOrDefault("count",0)).intValue()>0)activeDays++;}
                long published=works.stream().filter(work->"PUBLIC".equals(work.get("visibility"))).count();
                Map<String,Object> ownerStats=new LinkedHashMap<>(stats);
                ownerStats.put("activeDays",activeDays);
                ownerStats.put("published",published);
                request.setAttribute("insightUser",ownerStats);
            }catch(WorkService.WorkException ignored){}
        }
        boolean isAdmin=false;
        if(signedIn){
            try{isAdmin=AuthService.isAdmin((Long)authId);}catch(AuthService.AuthException ignored){}
        }
        request.setAttribute("isAdmin",isAdmin);
        if(page.equals("admin")){
            if(!isAdmin){response.sendError(403,"只有站长可以进入管理页");return;}
            try{request.setAttribute("adminSelfId",authId);request.setAttribute("adminData",AdminService.load((Long)authId));}
            catch(AdminService.AdminException error){response.sendError(error.status(),error.getMessage());return;}
        }
        String query=Objects.toString(request.getParameter("q"),"").strip();
        if(query.length()>100){response.sendError(400,"搜索内容过长");return;}
        String type=Objects.toString(request.getParameter("type"),catalog.getAssetCount()>0?"assets":"documents");
        if(!Set.of("assets","documents","plates").contains(type)){response.sendError(400,"未知的资料类型");return;}
        if(page.equals("catalog")&&type.equals("plates")){
            String context=Objects.toString(request.getParameter("context"),"all");
            if(!Set.of("all","patterns","ritual","background").contains(context)){response.sendError(400);return;}
            int number;
            try{number=Integer.parseInt(Objects.toString(request.getParameter("p"),"1"));}catch(NumberFormatException error){response.sendError(400);return;}
            List<CatalogService.Plate> matches=catalog.searchPlates(query,context);int pages=Math.max(1,(matches.size()+11)/12);
            if(number<1||number>pages){response.sendError(404);return;}
            request.setAttribute("plates",matches.subList((number-1)*12,Math.min(number*12,matches.size())));
            request.setAttribute("plateTotal",matches.size());request.setAttribute("platePage",number);request.setAttribute("platePages",pages);
            request.setAttribute("plateContext",context);
        }
        if(page.equals("community")){
            int communityPage=1;
            try{communityPage=Math.max(1,Integer.parseInt(Objects.toString(request.getParameter("p"),"1")));}catch(NumberFormatException ignored){}
            try{
                String focusWork=Objects.toString(request.getParameter("work"),"").strip();
                if(focusWork.matches("\\d{1,18}")){
                    int workPage=CommunityService.pageForWork(Long.parseLong(focusWork),12);
                    if(workPage>0)communityPage=workPage;
                }
                String guestHash=signedIn?null:cn.qingxiu.service.GuestIdentityService.deviceHash(request);
                Map<String,Object> gallery=CommunityService.gallery(authId instanceof Long id?id:0L,guestHash,communityPage,12);
                request.setAttribute("communityWorks",gallery);
            }catch(CommunityService.CommunityException error){
                request.setAttribute("communityError",error.getMessage());
            }
        }
        request.setAttribute("page",page);
        request.setAttribute("pageTitle",TITLES.get(page));
        request.setAttribute("catalog",catalog);
        request.setAttribute("query",query);
        request.setAttribute("catalogType",type);
        request.setAttribute("entries",catalog.search(query,type.equals("assets")));
        request.setAttribute("viewPath","/WEB-INF/views/pages/"+page+".jsp");
        response.setHeader("Cache-Control",Set.of("studio","works","account","assistant","recognize").contains(page)?"private, no-store":"no-cache");
        request.getRequestDispatcher("/WEB-INF/views/layout.jsp").forward(request,response);
    }
}
