import java.io.*;
import com.orihon.yoru.core.ImagePlacement;
import com.orihon.yoru.core.ImagePlacementKt;
class CropParity {
 public static void main(String[] args) throws Exception {
  BufferedReader input = new BufferedReader(new InputStreamReader(System.in));
  for (String line; (line=input.readLine()) != null;) {
   String[] v=line.split(",");
   ImagePlacement p=ImagePlacementKt.coverPlacement(Integer.parseInt(v[0]),Integer.parseInt(v[1]),Integer.parseInt(v[2]),Integer.parseInt(v[3]),Double.parseDouble(v[4]),Double.parseDouble(v[5]));
   System.out.println(p.getScale()+","+p.getLeft()+","+p.getTop()+","+p.getWidth()+","+p.getHeight());
  }
 }
}
