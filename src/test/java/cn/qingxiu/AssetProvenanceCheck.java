package cn.qingxiu;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.imageio.ImageIO;
import java.security.MessageDigest;
import java.util.*;

/** Independent read-back of distributed PNGs against their photographic source pixels and receipts. */
public final class AssetProvenanceCheck {
    public static void main(String[] args)throws Exception{
        JsonObject spec=JsonParser.parseString(Files.readString(Path.of("data/curation/ahp36-extraction.json"))).getAsJsonObject();
        JsonArray receipts=JsonParser.parseString(Files.readString(Path.of(spec.get("receipt").getAsString()))).getAsJsonArray();
        long total=0;
        for(JsonElement value:spec.getAsJsonArray("items")){
            JsonObject item=value.getAsJsonObject(),receipt=null;
            for(JsonElement candidate:receipts)if(candidate.getAsJsonObject().get("id").equals(item.get("id")))receipt=candidate.getAsJsonObject();
            require(receipt!=null,"Missing receipt");
            Path source=Path.of(item.get("source").getAsString()),output=Path.of(item.get("output").getAsString());
            require(hash(source).equals(receipt.get("sourceSha256").getAsString()),"Original photograph hash changed");
            require(hash(output).equals(receipt.get("outputSha256").getAsString()),"Cutout hash changed");
            BufferedImage original=ImageIO.read(source.toFile()),cutout=ImageIO.read(output.toFile());JsonArray region=item.getAsJsonArray("region");
            int x=region.get(0).getAsInt(),y=region.get(1).getAsInt(),kept=0,transparent=0;
            require(cutout.getWidth()==region.get(2).getAsInt()&&cutout.getHeight()==region.get(3).getAsInt(),"Region size changed");
            for(int row=0;row<cutout.getHeight();row++)for(int column=0;column<cutout.getWidth();column++){
                int pixel=cutout.getRGB(column,row);
                if((pixel>>>24)==0){transparent++;continue;}
                require((pixel&0xffffff)==(original.getRGB(x+column,y+row)&0xffffff),"A retained source pixel was redrawn or recolored");kept++;
            }
            require(kept==receipt.get("retainedPixels").getAsInt()&&transparent>0,"Mask or pixel count differs");
            total+=kept;
        }
        System.out.println("PASS: 3 photographic extractions; "+total+" retained pixels exactly match their source; hashes and transparent regions verified.");
    }
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private static String hash(Path path)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));}
}
