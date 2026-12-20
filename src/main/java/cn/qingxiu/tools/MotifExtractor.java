package cn.qingxiu.tools;

import com.google.gson.*;
import java.awt.Polygon;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Reproducible curation of specified photographic regions. No synthesis, inpainting or model is used. */
public final class MotifExtractor {
    private MotifExtractor(){}

    public static void main(String[] args) throws Exception {
        if(args.length!=1)throw new IllegalArgumentException("Usage: MotifExtractor <reviewed-extraction-spec.json>");
        Path workspace=Path.of("").toAbsolutePath().normalize();
        JsonObject spec=JsonParser.parseString(Files.readString(Path.of(args[0]),StandardCharsets.UTF_8)).getAsJsonObject();
        JsonArray receipts=new JsonArray();
        for(JsonElement value:spec.getAsJsonArray("items")){
            JsonObject item=value.getAsJsonObject();
            Path source=within(workspace,item.get("source").getAsString());
            Path output=within(workspace,item.get("output").getAsString());
            Path preview=within(workspace,item.get("preview").getAsString());
            BufferedImage original=ImageIO.read(source.toFile());
            if(original==null)throw new IllegalArgumentException("Unsupported source image");
            JsonArray region=item.getAsJsonArray("region");
            int x=region.get(0).getAsInt(),y=region.get(1).getAsInt(),width=region.get(2).getAsInt(),height=region.get(3).getAsInt();
            if(x<0||y<0||width<1||height<1||x+width>original.getWidth()||y+height>original.getHeight())throw new IllegalArgumentException("Region outside original photograph");
            Polygon outline=null;
            if(item.has("outline")){
                outline=new Polygon();
                for(JsonElement point:item.getAsJsonArray("outline")){JsonArray pair=point.getAsJsonArray();outline.addPoint(pair.get(0).getAsInt(),pair.get(1).getAsInt());}
            }
            String background=item.get("background").getAsString();
            if(!Set.of("RED_SILK","DARK_CLOTH","KEEP_IMAGE").contains(background))throw new IllegalArgumentException("Unknown reviewed background rule");
            BufferedImage cutout=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
            BufferedImage crop=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
            int kept=0;
            for(int row=0;row<height;row++)for(int column=0;column<width;column++){
                int rgb=original.getRGB(x+column,y+row),red=(rgb>>16)&255,green=(rgb>>8)&255,blue=rgb&255;
                int high=Math.max(red,Math.max(green,blue)),low=Math.min(red,Math.min(green,blue));
                boolean fabric=background.equals("RED_SILK")
                    ? red>70&&red>green*2.05&&red>blue*1.65&&blue>=green*.85
                    : background.equals("DARK_CLOTH")&&(high<68||high-low<22);
                boolean inside=outline==null||outline.contains(column+.5,row+.5);
                int alpha=inside&&!fabric?255:0;
                cutout.setRGB(column,row,alpha==0?0:(rgb&0xffffff)|(alpha<<24));crop.setRGB(column,row,rgb);
                if(alpha!=0){kept++;if((cutout.getRGB(column,row)&0xffffff)!=(rgb&0xffffff))throw new IllegalStateException("A retained pixel changed");}
            }
            removeSmallIslands(cutout,24);
            kept=0;for(int row=0;row<height;row++)for(int column=0;column<width;column++)if((cutout.getRGB(column,row)>>>24)!=0)kept++;
            if(kept<width*height*.08||(!background.equals("KEEP_IMAGE")&&kept>width*height*.92))throw new IllegalArgumentException("Review the extraction mask: unexpected retained area");
            Files.createDirectories(output.getParent());Files.createDirectories(preview.getParent());
            ImageIO.write(cutout,"png",output.toFile());ImageIO.write(crop,"png",preview.toFile());
            JsonObject receipt=new JsonObject();receipt.addProperty("id",item.get("id").getAsString());receipt.addProperty("sourceSha256",sha256(source));
            receipt.addProperty("outputSha256",sha256(output));receipt.addProperty("width",width);receipt.addProperty("height",height);
            receipt.addProperty("retainedPixels",kept);receipt.addProperty("retainedPixelsUnchanged",true);receipt.addProperty("method",background.equals("KEEP_IMAGE")?"Reviewed rectangular image sample; all original RGB retained, cloth included; not a seamless tile":"ROI + reviewed color-background mask + isolated components under 25 pixels removed; original RGB retained; no redraw or inpainting");
            receipts.add(receipt);System.out.println("Extracted "+item.get("id").getAsString()+": "+kept+" original pixels retained.");
        }
        Path receipt=within(workspace,spec.get("receipt").getAsString());Files.createDirectories(receipt.getParent());
        Files.writeString(receipt,new GsonBuilder().setPrettyPrinting().create().toJson(receipts)+"\n",StandardCharsets.UTF_8);
    }

    private static void removeSmallIslands(BufferedImage image,int maximum){
        int width=image.getWidth(),height=image.getHeight();boolean[] seen=new boolean[width*height];int[] queue=new int[width*height];
        for(int start=0;start<seen.length;start++){
            if(seen[start]||(image.getRGB(start%width,start/width)>>>24)==0)continue;
            int head=0,tail=1;queue[0]=start;seen[start]=true;
            while(head<tail){int position=queue[head++],x=position%width,y=position/width;
                for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                    int nx=x+dx,ny=y+dy;if(nx<0||nx>=width||ny<0||ny>=height)continue;int next=ny*width+nx;
                    if(!seen[next]&&(image.getRGB(nx,ny)>>>24)!=0){seen[next]=true;queue[tail++]=next;}
                }
            }
            if(tail<=maximum)for(int index=0;index<tail;index++)image.setRGB(queue[index]%width,queue[index]/width,0);
        }
    }

    private static Path within(Path workspace,String value){Path path=workspace.resolve(value).normalize();if(!path.startsWith(workspace))throw new IllegalArgumentException("Path outside workspace");return path;}
    private static String sha256(Path file)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));}
}
