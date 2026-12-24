package cn.qingxiu.service;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The curated registry is shared by JSP pages and JSON endpoints. No database is required for visual review. */
public final class CatalogService {
    private final List<Source> sources;
    private final List<Entry> records;
    private final List<Entry> assets;
    private final List<Entry> workbenchAssets;
    private final JsonArray publicAssets;
    private final List<Plate> plates;

    public CatalogService(InputStream evidence, InputStream manifest, InputStream catalog, InputStream plateInput) throws IOException {
        JsonObject registry = object(evidence);
        List<Source> sourceList = new ArrayList<>();
        for (JsonElement value : registry.getAsJsonArray("sources")) {
            JsonObject row = value.getAsJsonObject();
            String url = string(row,"url");
            if (!url.startsWith("https://")) throw new IOException("Source links must use HTTPS");
            sourceList.add(new Source(string(row,"id"),string(row,"title"),string(row,"publisher"),url,
                string(row,"locator"),string(row,"verifiedAt"),string(row,"license")));
        }
        sources = List.copyOf(sourceList);
        Set<String> sourceIds = new HashSet<>();
        sources.forEach(source -> sourceIds.add(source.id));
        List<Entry> documentList = new ArrayList<>();
        for (JsonElement value : registry.getAsJsonArray("records")) {
            JsonObject row = value.getAsJsonObject();
            List<String> refs = references(row);
            if (refs.isEmpty() || !sourceIds.containsAll(refs)) throw new IOException("Document lacks a registered source");
            documentList.add(new Entry(string(row,"id"),string(row,"name"),string(row,"category"),string(row,"project"),
                string(row,"description"),"", "",false,refs,string(row,"region"),"","","",0,0));
        }
        records = List.copyOf(documentList);
        JsonObject manifestRoot = object(manifest);
        Map<String,JsonObject> eligible = new LinkedHashMap<>();
        for (JsonElement value : manifestRoot.getAsJsonArray("assets")) {
            JsonObject row = value.getAsJsonObject();
            JsonObject proof = row.has("originEvidence") && row.get("originEvidence").isJsonObject() ? row.getAsJsonObject("originEvidence") : new JsonObject();
            if (flag(row,"editable") && flag(row,"displayAllowed") && string(row,"sourceType").equals("REAL")
                    && string(row,"verificationStatus").equals("VERIFIED") && string(row,"rightsStatus").equals("CLEARED")
                    && sourceIds.contains(string(proof,"sourceId")) && !string(proof,"referenceImageId").isBlank()
                    && localImage(string(row,"gallery")) && localImage(string(row,"cutout")) && localImage(string(row,"reference"))) {
                eligible.put(string(row,"id"),row);
                if(proof.has("figure"))assetFigures.put(string(row,"id"),proof.get("figure").getAsInt());
            }
        }
        List<Entry> imageList = new ArrayList<>();
        publicAssets = new JsonArray();
        for (JsonElement value : array(catalog)) {
            JsonObject row = value.getAsJsonObject();
            JsonObject media = eligible.get(string(row,"asset"));
            if (media == null) continue;
            List<String> refs = references(media);
            if (refs.isEmpty() || !sourceIds.containsAll(refs)) continue;
            Entry entry = new Entry(string(row,"id"),string(row,"name"),string(row,"category"),string(row,"project"),
                string(row,"description"),string(media,"gallery"),string(row,"asset"),true,refs,string(row,"region"),string(media,"license"),string(media,"reference"),string(media,"sampleType"),intValue(media,"pixelWidth"),intValue(media,"pixelHeight"));
            if(row.has("dna")&&row.get("dna").isJsonObject())entry.dna=row.getAsJsonObject("dna");
            imageList.add(entry);
            publicAssets.add(row.deepCopy());
        }
        assets = List.copyOf(imageList);
        for (Entry entry : assets) {
            JsonObject media=eligible.get(entry.asset);
            entry.attribution=string(media,"attribution");
            JsonObject proof=media.has("originEvidence")&&media.get("originEvidence").isJsonObject()?media.getAsJsonObject("originEvidence"):null;
            if(proof!=null){entry.originFigure=string(proof,"figure");entry.originPage=string(proof,"page");}
            if(media.has("displayVariant")){
                JsonObject variant=media.getAsJsonObject("displayVariant");
                if(string(variant,"reviewStatus").equals("APPROVED_FOR_DISPLAY")
                        && string(variant,"sourceType").equals("AI_GENERATED")
                        && string(variant,"masterMotifId").equals(entry.id)
                        && localImage(string(variant,"image"))){
                    entry.displayImage=string(variant,"image");
                    entry.redrawNote=string(variant,"reviewNote");
                }
            }
        }
        List<Entry> workbench = new ArrayList<>(assets.stream().filter(Entry::isHasRedraw).toList());
        Set<String> workbenchIds = new HashSet<>();
        workbench.forEach(entry -> workbenchIds.add(entry.id));
        for (JsonElement value : manifestRoot.getAsJsonArray("assets")) {
            JsonObject row = value.getAsJsonObject();
            if (!flag(row, "workbenchEligible")) continue;
            String id = string(row, "id");
            if (id.isBlank() || workbenchIds.contains(id)) continue;
            JsonObject variant = row.has("displayVariant") && row.get("displayVariant").isJsonObject()
                ? row.getAsJsonObject("displayVariant") : null;
            if (variant == null || !string(variant, "reviewStatus").equals("APPROVED_FOR_WORKBENCH")
                    || !string(variant, "sourceType").equals("AI_GENERATED")
                    || !string(variant, "masterMotifId").equals(id)
                    || !localImage(string(variant, "image"))) continue;
            List<String> refs = references(row);
            if (refs.isEmpty() || !sourceIds.containsAll(refs)) continue;
            Entry entry = new Entry(id, string(row, "label"), string(row, "category"), string(row, "project"),
                string(row, "description"), string(variant, "image"), id, false, refs, string(row, "region"),
                string(row, "license"), string(row, "reference"), "AI_EXTRACTION_REDRAW", 0, 0);
            entry.displayImage = string(variant, "image");
            entry.redrawNote = string(variant, "reviewNote");
            workbench.add(entry);
            workbenchIds.add(id);
        }
        workbenchAssets = List.copyOf(workbench);
        List<Plate> plateList=new ArrayList<>();
        Set<Integer> figureIds=new HashSet<>();
        for(JsonElement value:object(plateInput).getAsJsonArray("records")){
            JsonObject row=value.getAsJsonObject();int figure=row.get("figure").getAsInt();
            if(!sourceIds.contains(string(row,"sourceId"))||!localImage(string(row,"image"))
                    ||!localImage(string(row,"thumbnail"))||!string(row,"referenceUrl").startsWith("https://")
                    ||!figureIds.add(figure))throw new IOException("Invalid source plate");
            plateList.add(new Plate(row));
        }
        plates=List.copyOf(plateList);
    }

    public List<Source> getSources() { return sources; }
    public List<Entry> getRecords() { return records; }
    public List<Entry> getAssets() { return assets; }
    public List<Entry> getWorkbenchAssets() { return workbenchAssets; }
    public int getWorkbenchAssetCount() { return workbenchAssets.size(); }
    public int getOriginalAssetCount() { return (int) assets.stream().filter(entry -> !entry.getSampleType().equals("AI_EXTRACTION_REDRAW")).count(); }
    public int getAiExtractionCount() { return (int) assets.stream().filter(entry -> entry.getSampleType().equals("AI_EXTRACTION_REDRAW")).count(); }
    public int getAssetCount() { return assets.size(); }
    public int getDocumentCount() { return records.size(); }
    public int getSourceCount() { return sources.size(); }
    public long getSourceImageCount() { return assets.stream().map(Entry::getReferenceImage).distinct().count(); }
    public String getHeroImage() { return assets.isEmpty()?"":assets.get(0).referenceImage; }
    public List<Plate> getPlates(){return plates;}
    public int getPlateCount(){return plates.size();}
    public long getPatternPlateCount(){return plates.stream().filter(p->p.context.equals("patterns")).count();}
    public List<Plate> searchPlates(String query,String context){
        String term=Objects.toString(query,"").strip().toLowerCase(Locale.ROOT);
        return plates.stream().filter(p->context.equals("all")||p.context.equals(context))
            .filter(p->(p.title+" "+p.caption+" "+p.figure+" "+p.photographer).toLowerCase(Locale.ROOT).contains(term)).toList();
    }
    public Optional<Plate> findPlate(String id){return plates.stream().filter(p->p.id.equals(id)).findFirst();}
    public List<Entry> assetsForPlate(Plate plate){
        return assets.stream().filter(entry->eligibleFigure(entry.asset)==plate.figure).toList();
    }
    private final Map<String,Integer> assetFigures=new HashMap<>();
    private int eligibleFigure(String asset){return assetFigures.getOrDefault(asset,-1);}

    public List<Entry> search(String query, boolean imagesOnly) {
        String term = Objects.toString(query,"").strip().toLowerCase(Locale.ROOT);
        return (imagesOnly ? assets : records).stream()
            .filter(entry -> (entry.name + entry.category + entry.project + entry.description).toLowerCase(Locale.ROOT).contains(term))
            .toList();
    }

    public Optional<Entry> find(String id) {
        return java.util.stream.Stream.concat(assets.stream(),records.stream()).filter(entry -> entry.id.equals(id)).findFirst();
    }

    public List<Source> sourcesFor(Entry entry) { return sources.stream().filter(source -> entry.sourceIds.contains(source.id)).toList(); }

    public Map<String,Object> catalogPayload() {
        return Map.of("source","CURATED_LOCAL","items",publicAssets,"documentCount",records.size(),"sourceCount",sources.size(),"sourceImageCount",getSourceImageCount());
    }

    public Map<String,Object> analytics() {
        Map<String,Integer> categories = new TreeMap<>(), regions = new TreeMap<>();
        Map<String,Integer> dimensions = new LinkedHashMap<>(), colors = new TreeMap<>(), sampleTypes = new TreeMap<>(), sourceAssets = new TreeMap<>();
        Map<String,Map<String,Integer>> categoryDimensions = new TreeMap<>();
        List<String> dimensionKeys = List.of("category","elements","colors","composition","meaning","region");
        for (String key : dimensionKeys) dimensions.put(key, 0);
        assets.forEach(entry -> {
            categories.merge(entry.category,1,Integer::sum);
            if (!entry.region.isBlank()) regions.merge(entry.region,1,Integer::sum);
            Map<String,Integer> byCategory = categoryDimensions.computeIfAbsent(entry.category, ignored -> {
                Map<String,Integer> row = new LinkedHashMap<>();
                for (String key : dimensionKeys) row.put(key, 0);
                return row;
            });
            for (String key : dimensionKeys) {
                if (hasDimension(entry, key)) {
                    dimensions.merge(key, 1, Integer::sum);
                    byCategory.merge(key, 1, Integer::sum);
                }
            }
            entry.getDnaColors().forEach(color -> colors.merge(color, 1, Integer::sum));
            sampleTypes.merge(entry.getSampleType(), 1, Integer::sum);
            entry.getSourceIds().forEach(source -> sourceAssets.merge(source, 1, Integer::sum));
        });
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("source","CURATED_LOCAL");
        result.put("assetCount",assets.size());
        result.put("documentCount",records.size());
        result.put("sourceCount",sources.size());
        result.put("sourceImageCount",getSourceImageCount());
        result.put("categories",categories);
        result.put("regions",regions);
        result.put("dimensions",dimensions);
        result.put("colors",colors);
        result.put("sampleTypes",sampleTypes);
        result.put("sourceAssets",sourceAssets);
        result.put("categoryDimensions",categoryDimensions);
        result.put("scope","仅统计本站已核验图像与登记文献，不代表青海非遗总量；DNA 空字段保持未知，不补造");
        return result;
    }

    private static boolean hasDimension(Entry entry, String key) {
        return switch (key) {
            case "category" -> !entry.getDnaCategory().isBlank();
            case "elements" -> !entry.getDnaElements().isEmpty();
            case "colors" -> !entry.getDnaColors().isEmpty();
            case "composition" -> !entry.getDnaComposition().isEmpty();
            case "meaning" -> !entry.getDnaMeaning().isEmpty();
            case "region" -> !entry.getDnaRegion().isBlank();
            default -> false;
        };
    }

    private static boolean localImage(String path) { return path.matches("assets/images/[A-Za-z0-9/_-]+\\.(png|webp|jpg|jpeg)"); }
    private static String string(JsonObject row,String key) { JsonElement value=row.get(key);return value==null||value.isJsonNull()?"":value.getAsString(); }
    private static boolean flag(JsonObject row,String key) { return row.has(key)&&row.get(key).isJsonPrimitive()&&row.get(key).getAsBoolean(); }
    private static int intValue(JsonObject row,String key) { JsonElement value=row.get(key);return value==null||!value.isJsonPrimitive()?0:value.getAsInt(); }
    private static List<String> references(JsonObject row) {
        if (!row.has("sourceIds") || !row.get("sourceIds").isJsonArray()) return List.of();
        List<String> ids=new ArrayList<>();row.getAsJsonArray("sourceIds").forEach(value->ids.add(value.getAsString()));return List.copyOf(ids);
    }
    private static JsonObject object(InputStream input) throws IOException { return read(input).getAsJsonObject(); }
    private static JsonArray array(InputStream input) throws IOException { return read(input).getAsJsonArray(); }
    private static JsonElement read(InputStream input) throws IOException {
        if(input==null)throw new IOException("Missing curated registry");
        try(input;Reader reader=new InputStreamReader(input,StandardCharsets.UTF_8)){return JsonParser.parseReader(reader);}
        catch(JsonParseException|IllegalStateException error){throw new IOException("Invalid curated registry",error);}
    }

    public static final class Source {
        private final String id,title,publisher,url,locator,verifiedAt,license;
        Source(String id,String title,String publisher,String url,String locator,String verifiedAt,String license){this.id=id;this.title=title;this.publisher=publisher;this.url=url;this.locator=locator;this.verifiedAt=verifiedAt;this.license=license;}
        public String getId(){return id;} public String getTitle(){return title;} public String getPublisher(){return publisher;}
        public String getUrl(){return url;} public String getLocator(){return locator;} public String getVerifiedAt(){return verifiedAt;} public String getLicense(){return license;}
    }

    public static final class Entry {
        private final String id,name,category,project,description,image,asset,region,license,referenceImage,sampleType;
        private JsonObject dna = new JsonObject();
        private final int pixelWidth,pixelHeight;
        private String displayImage="",redrawNote="";
        private String attribution="",originFigure="",originPage="";
        private final boolean editable;
        private final List<String> sourceIds;
        Entry(String id,String name,String category,String project,String description,String image,String asset,boolean editable,List<String> sourceIds,String region,String license,String referenceImage,String sampleType,int pixelWidth,int pixelHeight){this.id=id;this.name=name;this.category=category;this.project=project;this.description=description;this.image=image;this.asset=asset;this.editable=editable;this.sourceIds=sourceIds;this.region=region;this.license=license;this.referenceImage=referenceImage;this.sampleType=sampleType;this.pixelWidth=pixelWidth;this.pixelHeight=pixelHeight;}
        public String getId(){return id;} public String getName(){return name;} public String getCategory(){return category;} public String getProject(){return project;}
        public String getDescription(){return description;} public String getImage(){return image;} public String getAsset(){return asset;}
        public boolean isEditable(){return editable;} public List<String> getSourceIds(){return sourceIds;} public String getRegion(){return region;} public String getLicense(){return license;}
        public String getReferenceImage(){return referenceImage;}
        public String getDisplayImage(){return displayImage.isBlank()?image:displayImage;}
        public String getAttribution(){return attribution;}
        public String getOriginFigure(){return originFigure;}
        public String getOriginPage(){return originPage;}
        public boolean isHasRedraw(){return !displayImage.isBlank();}
        public String getRedrawNote(){return redrawNote;}
        public String getSampleType(){return sampleType;}
        public String getSampleLabel(){return switch(sampleType){
            case "RECTANGULAR_SAMPLE" -> "矩形取样 · 含布底";
            case "MASKED_CUTOUT" -> "背景剥离抠图";
            case "AI_EXTRACTION_REDRAW" -> "AI 提取重绘";
            default -> "原图有据";
        };}
        public JsonObject getDna(){return dna;}
        public String getDnaJson(){return dna.toString();}
        public String getDnaCategory(){return dnaString("category");}
        public List<String> getDnaElements(){return dnaList("elements");}
        public List<String> getDnaColors(){return dnaList("colors");}
        public List<String> getDnaComposition(){return dnaList("composition");}
        public List<String> getDnaMeaning(){return dnaList("meaning");}
        public String getDnaRegion(){return dnaString("region");}
        public int getDnaFilled(){
            int count=0;
            if(!getDnaCategory().isBlank())count++;
            if(!getDnaElements().isEmpty())count++;
            if(!getDnaColors().isEmpty())count++;
            if(!getDnaComposition().isEmpty())count++;
            if(!getDnaMeaning().isEmpty())count++;
            if(!getDnaRegion().isBlank())count++;
            return count;
        }
        private String dnaString(String key){JsonElement value=dna.get(key);return value==null||value.isJsonNull()?"":value.getAsString();}
        public String getDnaColorHex(String name){
            return switch (name) {
                case "墨绿" -> "#1f4d3a"; case "明黄" -> "#f2c14e"; case "朱红" -> "#c43b2f";
                case "橘红" -> "#e56b3f"; case "橙红" -> "#d9542b"; case "橙黄" -> "#e8a33d";
                case "正红" -> "#b52a2a"; case "洋红" -> "#c2185b"; case "深红" -> "#7f1d1d";
                case "深绿" -> "#14532d"; case "湖蓝" -> "#2a7f8f"; case "灰" -> "#8a8f8c";
                case "玫红" -> "#d94f70"; case "白色" -> "#f5f2e9"; case "米白" -> "#e8dfcf";
                case "粉红" -> "#e8a0b0"; case "粉色" -> "#e6b3c0"; case "紫红" -> "#7e2a53";
                case "翠绿" -> "#2e8b57"; case "金黄" -> "#d4a017"; case "靛蓝" -> "#264e70";
                default -> "#BE925B";
            };
        }
        private List<String> dnaList(String key){
            JsonElement value=dna.get(key);
            if(value==null||!value.isJsonArray())return List.of();
            List<String> values=new ArrayList<>();
            for(JsonElement item:value.getAsJsonArray())if(!item.isJsonNull()&&!item.getAsString().isBlank())values.add(item.getAsString());
            return List.copyOf(values);
        }
        public int getPixelWidth(){return pixelWidth;} public int getPixelHeight(){return pixelHeight;}
        public String getPixelSize(){return pixelWidth>0&&pixelHeight>0?pixelWidth+" × "+pixelHeight+" px":"";}
    }

    public static final class Plate {
        private final String id,title,context,contextLabel,image,thumbnail,photographer,license,referenceUrl,caption,captionScope;
        private final int figure,printedPage;
        Plate(JsonObject row){
            id=string(row,"id");title=string(row,"title");context=string(row,"context");contextLabel=string(row,"contextLabel");
            image=string(row,"image");thumbnail=string(row,"thumbnail");photographer=string(row,"photographer");
            license=string(row,"license");referenceUrl=string(row,"referenceUrl");caption=string(row,"caption");captionScope=string(row,"captionScope");
            figure=row.get("figure").getAsInt();printedPage=row.get("printedPage").getAsInt();
        }
        public String getId(){return id;} public String getTitle(){return title;} public String getContext(){return context;}
        public String getContextLabel(){return contextLabel;} public String getImage(){return image;} public String getThumbnail(){return thumbnail;}
        public String getPhotographer(){return photographer;} public String getLicense(){return license;} public String getReferenceUrl(){return referenceUrl;}
        public String getCaption(){return caption;} public String getCaptionScope(){return captionScope;}
        public int getFigure(){return figure;} public int getPrintedPage(){return printedPage;}
    }
}
