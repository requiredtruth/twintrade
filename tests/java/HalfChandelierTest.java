import com.twintrade.app.MarketStore;
import org.json.*;
public final class HalfChandelierTest {
 static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
 static void near(double a,double b){check(Math.abs(a-b)<1e-5,"Expected "+b+" got "+a);}
 static JSONObject position()throws Exception{return new JSONObject(MarketStore.book()).getJSONArray("positions").getJSONObject(0);}
 static String rule(boolean on){return "{\"tp\":0,\"sl\":0,\"trail\":0,\"atr\":0,\"half\":"+on+"}";}
 static void seedMinutes(int pair,long minute)throws Exception{
  JSONArray bars=new JSONArray();
  for(int i=15;i>=1;i--)bars.put(new JSONObject().put("t",minute-i*60000L)
   .put("o",1000).put("h",1005).put("l",995).put("c",1000).put("source","gains-history"));
  MarketStore.merge(pair,bars);
 }
 static void open(int pair,boolean longSide,long stamp)throws Exception {
  MarketStore.tick(pair,1000,stamp);
  String queued=MarketStore.open(pair,longSide,10,1.1,"{\"fee\":0,\"slip\":0,\"borrow\":0,\"funding\":0,\"liq\":90}");
  check(queued.startsWith("PENDING:"),queued);
  MarketStore.advancePendingForTests(pair,1000,Long.parseLong(queued.substring(8)));
  check(position().getInt("pair")==pair,"wrong position pair");
 }
 public static void main(String[] args)throws Exception{
  MarketStore.init(new android.content.Context());MarketStore.reset();
  long minute=System.currentTimeMillis()/60000L*60000L;
  open(0,true,System.currentTimeMillis()-1000);
  String id=position().getString("id");
  check(MarketStore.setExits(id,rule(true)).contains("15 consecutive"),"must block incomplete candles");
  seedMinutes(0,minute);
  check(MarketStore.setExits(id,rule(true)).equals("OK"),"long arm failed");
  JSONObject e=position().getJSONObject("exits");near(e.getDouble("halfStop"),970);near(e.getDouble("halfBest"),1000);
  MarketStore.tick(0,3000,System.currentTimeMillis());e=position().getJSONObject("exits");
  near(e.getDouble("halfStop"),1970);near(e.getDouble("halfBest"),3000);
  MarketStore.tick(0,2400,System.currentTimeMillis());near(position().getJSONObject("exits").getDouble("halfStop"),1970);
  check(MarketStore.setExits(id,rule(true)).equals("OK"),"save should keep half stop");
  near(position().getJSONObject("exits").getDouble("halfStop"),1970);
  check(MarketStore.setExits(id,rule(false)).equals("OK"),"turn off failed");
  check(!position().getJSONObject("exits").getBoolean("half"),"still enabled");
  MarketStore.tick(0,1900,System.currentTimeMillis());check(new JSONObject(MarketStore.book()).getJSONArray("pending").length()==0,"disabled exit triggered");
  MarketStore.reset();seedMinutes(1,minute);open(1,false,System.currentTimeMillis()-1000);id=position().getString("id");
  check(MarketStore.setExits(id,rule(true)).equals("OK"),"short arm failed");
  near(position().getJSONObject("exits").getDouble("halfStop"),1030);
  MarketStore.tick(1,800,System.currentTimeMillis());near(position().getJSONObject("exits").getDouble("halfStop"),930);
  MarketStore.tick(1,935,System.currentTimeMillis());
  JSONObject pending=new JSONObject(MarketStore.book()).getJSONArray("pending").getJSONObject(0);
  check(pending.getString("reason").equals("Half a Chandelier exit"),"short reverse trigger failed");
  System.out.println("PASS: native paper Half a Chandelier ATR gate, long/short 0.5x steps, save/off, reversal.");
 }
}
