package com.twintrade.app;
import android.content.*;import org.json.*;import java.util.*;
/** One synchronized owner of prices, candles and the paper ledger, shared by UI and foreground service. */
public final class MarketStore {
 private static Context context;private static JSONObject book;private static long saved=0;
 private static final HashMap<Integer,Long> candleRevisions=new HashMap<>();
 private static String cachedBook;
 private static void revise(int pair){candleRevisions.put(pair,candleRevisions.getOrDefault(pair,0L)+1);}
 private static final TreeMap<Long,JSONObject> btc=new TreeMap<>(),eth=new TreeMap<>();
 private static final HashMap<Integer,TreeMap<Long,JSONObject>> extra=new HashMap<>();
 private static final HashMap<Integer,Double> indexPrices=new HashMap<>();
 private static final HashMap<Integer,Long> indexTimes=new HashMap<>();
 public static synchronized void indexTick(int pair,double value,long time){if(pair<0||pair>1000||!Double.isFinite(value)||value<=0||time<=0||time>System.currentTimeMillis()||time<indexTimes.getOrDefault(pair,0L))return;indexPrices.put(pair,value);indexTimes.put(pair,time);}
 private static final HashMap<Integer,Double> xprices=new HashMap<>();
 private static final HashMap<Integer,Long> xtimes=new HashMap<>();
 public static synchronized double priceOf(int pair){return pair==0?prices[0]:pair==1?prices[1]:xprices.getOrDefault(pair,0.0);}
 public static synchronized long timeOf(int pair){return pair==0?times[0]:pair==1?times[1]:xtimes.getOrDefault(pair,0L);}
 private static final HashMap<Integer,Double> caps=new HashMap<>(),mins=new HashMap<>();
 public static synchronized void updateCaps(String raw){try{JSONArray a=new JSONArray(raw);HashMap<Integer,Double> next=new HashMap<>(),nextMin=new HashMap<>();for(int i=0;i<a.length();i++){JSONObject m=a.getJSONObject(i);int pair=m.getInt("pairIndex");double cap=m.getDouble("maxLeverage"),min=m.optDouble("minLeverage",1.1);if(pair>=0&&pair<=1000&&Double.isFinite(cap)&&cap>=0&&Double.isFinite(min)&&min>0){next.put(pair,cap);nextMin.put(pair,min);}}caps.clear();caps.putAll(next);mins.clear();mins.putAll(nextMin);}catch(Exception ignored){}}
 private static double minLev(int pair){return mins.getOrDefault(pair,1.1);}
 private static double maxLev(int pair){return caps.getOrDefault(pair,pair==0?200.0:(pair==1||pair==300||pair==313||pair==327)?500.0:0.0);}
 private static void validateCost(JSONObject c)throws JSONException{if(c.has("fundingSide")&&!Double.isFinite(c.getDouble("fundingSide")))throw new JSONException("Invalid side funding rate");for(String k:new String[]{"fee","slip","borrow","funding","liq"})if(!Double.isFinite(c.getDouble(k)))throw new JSONException("Invalid cost assumptions");if(c.getDouble("fee")<0||c.getDouble("slip")<0||c.getDouble("slip")>=100||c.getDouble("borrow")<0||c.getDouble("liq")<=0||c.getDouble("liq")>100)throw new JSONException("Cost assumptions outside allowed range");}
 private static boolean validOhlc(double o,double h,double l,double c){return Double.isFinite(o)&&Double.isFinite(h)&&Double.isFinite(l)&&Double.isFinite(c)&&l>0&&h>=Math.max(o,c)&&l<=Math.min(o,c)&&h>=l;}
 private static boolean fresh(int pair,long now){long t=timeOf(pair);return priceOf(pair)>0&&t>0&&t<=now&&now-t<5000;}

 private static final double[] prices={0,0};private static final long[] times={0,0};
 static volatile long lastAcceptedFrame=0;static volatile String feedError="";
 static volatile String status="Starting monitor",historyStatus="Loading Gains history";static volatile boolean running=false;
 public static synchronized void init(Context c){if(context!=null)return;context=c.getApplicationContext();try{String raw=context.getSharedPreferences("market",0).getString("book","");if(!raw.isEmpty()){book=new JSONObject(raw);if(!book.has("pending"))book.put("pending",new JSONArray());}JSONObject data=new JSONObject(context.getSharedPreferences("market",0).getString("candles","{}"));for(Iterator<String> it=data.keys();it.hasNext();){String key=it.next();JSONArray a=data.optJSONArray(key);if(a!=null)merge(Integer.parseInt(key),a);}}catch(Exception ignored){}}
 private static TreeMap<Long,JSONObject> map(int pair){return pair==0?btc:pair==1?eth:extra.computeIfAbsent(pair,k->new TreeMap<>());}
 public static synchronized void seed(String raw){try{if(book==null){book=new JSONObject(raw);save(true);}}catch(Exception ignored){}}
 public static synchronized String book(){try{if(book==null)book=new JSONObject("{\"cash\":100,\"positions\":[],\"history\":[],\"pending\":[]}");if(!book.has("pending"))book.put("pending",new JSONArray());if(cachedBook==null)cachedBook=book.toString();return cachedBook;}catch(Exception e){return "{}";}}
 public static synchronized void tick(int pair,double price,long now){if(pair<0||pair>1000||!Double.isFinite(price)||price<=0||now<=0||now>System.currentTimeMillis()||now<timeOf(pair))return;if(pair<2){prices[pair]=price;times[pair]=now;}else{xprices.put(pair,price);xtimes.put(pair,now);}long t=now/60000*60000;try{TreeMap<Long,JSONObject> m=map(pair);JSONObject candle=m.get(t);if(candle==null||"gap-fill".equals(candle.optString("source"))){candle=new JSONObject().put("t",t).put("o",price).put("h",price).put("l",price).put("c",price).put("source","gains-live");m.put(t,candle);fillGaps(m);revise(pair);}else{candle.put("source","gains-live");candle.put("h",Math.max(candle.getDouble("h"),price)).put("l",Math.min(candle.getDouble("l"),price)).put("c",price);}while(m.size()>600)m.pollFirstEntry();if(book!=null){processPending(pair,price,now);JSONArray ps=book.getJSONArray("positions");for(int j=ps.length()-1;j>=0;j--){JSONObject p=ps.getJSONObject(j);if(p.getInt("pair")!=pair)continue;if(value(p,price,now)<=-p.getDouble("amount")*p.getJSONObject("cost").getDouble("liq")/100)queueClose(p,"Liquidated",now);else if(p.has("exits")&&!closing(p.getString("id"))){String reason=exitReason(p,price,now,m);if(reason!=null)queueClose(p,reason,now);}}}save(false);}catch(Exception ignored){}}
 public static synchronized void merge(int pair,JSONArray a)throws JSONException {TreeMap<Long,JSONObject> m=map(pair);String before=new JSONArray(m.values()).toString();for(int i=0;i<a.length();i++){JSONObject input=a.getJSONObject(i);if(!validOhlc(input.getDouble("o"),input.getDouble("h"),input.getDouble("l"),input.getDouble("c")))continue;long t=input.getLong("t");if(t>=1000000000L&&t<1000000000000L)t*=1000;t=t/60000*60000;if(t<=0||t>System.currentTimeMillis())continue;JSONObject c=new JSONObject(input.toString()).put("t",t),old=m.get(t);if(old==null||"gap-fill".equals(old.optString("source"))||"gains-history".equals(c.optString("source"))&&t<System.currentTimeMillis()/60000*60000||!"gains-live".equals(old.optString("source")))m.put(t,c);}fillGaps(m);while(m.size()>600)m.pollFirstEntry();if(!before.equals(new JSONArray(m.values()).toString()))revise(pair);}
 private static void fillGaps(TreeMap<Long,JSONObject> m)throws JSONException {m.entrySet().removeIf(e->"gap-fill".equals(e.getValue().optString("source")));if(m.isEmpty())return;long floor=m.lastKey()-599*60000L;Long prev=null;double close=0;for(Long t:new ArrayList<Long>(m.keySet())){if(prev!=null)for(long k=Math.max(prev+60000L,floor);k<t;k+=60000L)m.put(k,new JSONObject().put("t",k).put("o",close).put("h",close).put("l",close).put("c",close).put("source","gap-fill"));close=m.get(t).getDouble("c");prev=t;}while(m.size()>600)m.pollFirstEntry();}
 public static synchronized void seedOhlc(int pair,double o,double h,double l,double close,long now){if(pair<0||pair>1000||!validOhlc(o,h,l,close)||now<=0||now>System.currentTimeMillis())return;try{long t=now/60000*60000;TreeMap<Long,JSONObject> m=map(pair);JSONObject c=m.get(t);if(c==null||!"gains-live".equals(c.optString("source")))m.put(t,new JSONObject().put("t",t).put("o",o).put("h",h).put("l",l).put("c",close).put("source","gains-charts"));fillGaps(m);revise(pair);while(m.size()>600)m.pollFirstEntry();}catch(Exception ignored){}}
 public static synchronized String snapshot(){return snapshotFor(-1,-1);}
 public static synchronized String snapshotFor(int selected,long revision){try{JSONObject xp=new JSONObject(),xt=new JSONObject(),xc=new JSONObject();for(Map.Entry<Integer,Double> e:xprices.entrySet())xp.put(""+e.getKey(),e.getValue());for(Map.Entry<Integer,Long> e:xtimes.entrySet())xt.put(""+e.getKey(),e.getValue());for(Map.Entry<Integer,TreeMap<Long,JSONObject>> e:extra.entrySet())if(selected<0)xc.put(""+e.getKey(),new JSONArray(e.getValue().values()));JSONObject ip=new JSONObject(),it=new JSONObject();for(Map.Entry<Integer,Double> e:indexPrices.entrySet())ip.put(""+e.getKey(),e.getValue());for(Map.Entry<Integer,Long> e:indexTimes.entrySet())it.put(""+e.getKey(),e.getValue());JSONObject selectedCandles=new JSONObject();long current=candleRevisions.getOrDefault(selected,0L);if(selected>=0){TreeMap<Long,JSONObject> m=map(selected);selectedCandles.put(""+selected,current!=revision?new JSONArray(m.values()):new JSONArray(m.isEmpty()?Collections.emptyList():Collections.singletonList(m.lastEntry().getValue())));}
 return new JSONObject().put("candleRevision",current).put("selectedCandles",selectedCandles).put("indexPrices",ip).put("indexTimes",it).put("pricesByPair",xp).put("timesByPair",xt).put("candlesByPair",xc).put("prices",new JSONArray(prices)).put("times",new JSONArray(times)).put("candles",selected<0?new JSONArray().put(new JSONArray(btc.values())).put(new JSONArray(eth.values())):new JSONArray()).put("status",status).put("feedError",feedError).put("lastAcceptedFrame",lastAcceptedFrame).put("keepAlive",context!=null&&context.getSharedPreferences("market",0).getBoolean("keepAlive",true)).put("history",historyStatus).put("running",running).toString();}catch(Exception e){return "{}";}}
 public static synchronized void save(boolean force){if(force)cachedBook=null;if(context==null||(!force&&System.currentTimeMillis()-saved<5000))return;saved=System.currentTimeMillis();JSONObject c=new JSONObject();try{c.put("0",new JSONArray(btc.values())).put("1",new JSONArray(eth.values()));for(Map.Entry<Integer,TreeMap<Long,JSONObject>> x:extra.entrySet())c.put(""+x.getKey(),new JSONArray(x.getValue().values()));SharedPreferences.Editor e=context.getSharedPreferences("market",0).edit().putString("candles",c.toString());if(book!=null)e.putString("book",book.toString());if(force)e.commit();else e.apply();}catch(Exception ignored){}}
 private static double[] holding(JSONObject p,long now)throws JSONException {
  JSONObject c=p.getJSONObject("cost"),cp=p.optJSONObject("holdingCheckpoint");double n=p.getDouble("amount")*p.getDouble("lev"),d=p.getBoolean("long")?1:-1,rate=c.has("fundingSide")?c.getDouble("fundingSide"):d*c.getDouble("funding"),hours=Math.max(0,now-(cp==null?p.getLong("opened"):cp.getLong("at")))/3600000.;
  return new double[]{(cp==null?0:cp.getDouble("borrow"))+n*c.getDouble("borrow")/100*hours,(cp==null?0:cp.getDouble("funding"))+n*rate/100*hours};
 }
 public static synchronized int recoverHoldingRates(int pair,double borrowLong,double borrowShort,double fundLong,double fundShort,long now){
  if(!Double.isFinite(borrowLong)||!Double.isFinite(borrowShort)||!Double.isFinite(fundLong)||!Double.isFinite(fundShort)||borrowLong<0||borrowShort<0||now>System.currentTimeMillis()||now<=0)return 0;
  int count=0;try{JSONArray ps=new JSONObject(book()).getJSONArray("positions");for(int i=0;i<ps.length();i++){JSONObject p=ps.getJSONObject(i),c=p.getJSONObject("cost");if(p.getInt("pair")!=pair||!c.optString("holdingSource").contains("market rates unavailable")||now<p.getLong("opened"))continue;double[] h=holding(p,now);p.put("holdingCheckpoint",new JSONObject().put("at",now).put("borrow",h[0]).put("funding",h[1]));boolean side=p.getBoolean("long");c.put("borrow",side?borrowLong:borrowShort).put("fundingSide",side?fundLong:fundShort).put("holdingSource","Polygon market rate recovered; prior holding preserved");count++;}if(count>0){book.put("positions",ps);save(true);}}catch(Exception ignored){}return count;
 }
 private static double value(JSONObject p,double price,long now)throws JSONException {JSONObject c=p.getJSONObject("cost");double n=p.getDouble("amount")*p.getDouble("lev"),d=p.getBoolean("long")?1:-1,exit=price*(1-d*c.getDouble("slip")/100);double[] h=holding(p,now);return n*d*(exit/p.getDouble("entry")-1)-n*c.getDouble("fee")/50-h[0]-h[1];}
 private static JSONObject settlement(JSONObject p,double price,long now)throws JSONException{JSONObject c=p.getJSONObject("cost");double amount=p.getDouble("amount"),n=amount*p.getDouble("lev"),d=p.getBoolean("long")?1:-1,exit=price*(1-d*c.getDouble("slip")/100),rate=c.getDouble("borrow")+(c.has("fundingSide")?c.getDouble("fundingSide"):d*c.getDouble("funding")),gross=n*d*(exit/p.getDouble("entry")-1),openFee=n*c.getDouble("fee")/100,closeFee=openFee;double[] h=holding(p,now);double hold=h[0]+h[1],raw=gross-openFee-closeFee-hold,net=Math.max(-amount,raw);return new JSONObject().put("gross",gross).put("openFee",openFee).put("closeFee",closeFee).put("hold",hold).put("borrow",h[0]).put("funding",h[1]).put("holdRate",rate).put("net",net).put("lossLimitAdjustment",net-raw).put("payout",Math.max(0,amount+net)).put("price",price).put("at",now);}
 public static synchronized double[] paperSoundState(int selected){double total=0,exposure=0;int count=0;try{JSONArray ps=new JSONObject(book()).getJSONArray("positions");for(int i=0;i<ps.length();i++){JSONObject p=ps.getJSONObject(i);int pair=p.getInt("pair");if(pair!=selected&&!(selected==0&&pair==300))continue;double px=priceOf(pair);exposure+=(p.getBoolean("long")?1:-1)*p.getDouble("amount")*p.getDouble("lev")/p.getDouble("entry");if(!(px>0))continue;total+=value(p,px,System.currentTimeMillis());count++;}}catch(Exception ignored){}return new double[]{count==0?Double.NaN:total/count,exposure};}
 public static volatile String paperEvent="";
 public static synchronized JSONObject lastPaperClose(String event){
  try{JSONObject p=new JSONObject(book()).getJSONArray("history").getJSONObject(0);return event.equals(p.getString("id")+":"+p.getString("status"))?p:null;}catch(Exception e){return null;}
 }
 public static synchronized String latestPaperCloseId(){
  JSONArray history=book==null?null:book.optJSONArray("history");
  JSONObject latest=history==null?null:history.optJSONObject(0);
  return latest==null?"":latest.optString("id");
 }
 public static synchronized java.util.ArrayDeque<JSONObject> paperClosesSince(String id){
  java.util.ArrayDeque<JSONObject> result=new java.util.ArrayDeque<>();
  JSONArray history=book==null?null:book.optJSONArray("history");
  if(history!=null)for(int i=0;i<history.length();i++){
   JSONObject close=history.optJSONObject(i);
   if(close==null||id.equals(close.optString("id")))break;
   result.addFirst(close);
  }
  return result;
 }
 public static synchronized int lastLiquidationSide(){try{if(!paperEvent.endsWith(":Liquidated"))return 0;JSONObject p=new JSONObject(book()).getJSONArray("history").getJSONObject(0);return p.getString("id").equals(paperEvent.substring(0,paperEvent.lastIndexOf(':')))?p.getBoolean("long")?1:-1:0;}catch(Exception e){return 0;}}
 private static void closeAt(JSONObject p,double price,long now,String reason)throws JSONException {JSONObject receipt=settlement(p,price,now);JSONArray old=book.getJSONArray("positions"),next=new JSONArray();for(int i=0;i<old.length();i++)if(!old.getJSONObject(i).getString("id").equals(p.getString("id")))next.put(old.getJSONObject(i));book.put("positions",next).put("cash",book.getDouble("cash")+receipt.getDouble("payout"));paperEvent=p.getString("id")+":"+reason;p.put("net",receipt.getDouble("net")).put("settlement",receipt).put("exit",price).put("closed",now).put("status",reason);JSONArray h=new JSONArray().put(p),previous=book.getJSONArray("history");for(int i=0;i<Math.min(199,previous.length());i++)h.put(previous.get(i));book.put("history",h);save(true);}

 private static String queueClose(JSONObject p,String reason,long now)throws JSONException {JSONArray q=book.getJSONArray("pending");for(int i=0;i<q.length();i++){JSONObject x=q.getJSONObject(i);if("close".equals(x.optString("action"))&&p.getString("id").equals(x.optString("positionId"))){if("Liquidated".equals(reason)&&!"Liquidated".equals(x.optString("reason"))){x.put("reason",reason);p.put("status","Liquidated triggered · pending execution");save(true);}return "PENDING:"+x.getLong("due");}}long due=now+PaperExecutionDelay.sample();q.put(new JSONObject().put("id","q"+UUID.randomUUID()).put("action","close").put("positionId",p.getString("id")).put("pair",p.getInt("pair")).put("reason",reason).put("submitted",now).put("due",due));p.put("status",reason+" triggered · pending execution");save(true);return "PENDING:"+due;}
 private static void processPending(int pair,double price,long now)throws JSONException {JSONArray q=book.getJSONArray("pending"),next=new JSONArray();boolean changed=false;for(int i=0;i<q.length();i++){JSONObject x=q.getJSONObject(i);if(x.getInt("pair")!=pair||x.getLong("due")>now){next.put(x);continue;}changed=true;if("open".equals(x.getString("action"))){JSONObject c=x.getJSONObject("cost");double amount=x.getDouble("amount"),lev=x.getDouble("lev");boolean side=x.getBoolean("long");JSONObject p=new JSONObject().put("id",x.getString("positionId")).put("pair",pair).put("long",side).put("amount",amount).put("lev",lev).put("entry",price*(1+(side?1:-1)*c.getDouble("slip")/100)).put("opened",now).put("cost",c).put("status","Paper open · delayed fill").put("kind","paper");if(value(p,price,now)<=-amount*c.getDouble("liq")/100){book.put("cash",book.getDouble("cash")+amount);paperEvent=p.getString("id")+":Open rejected";}else{book.getJSONArray("positions").put(p);paperEvent=p.getString("id")+":Opened";}}else{JSONArray ps=book.getJSONArray("positions");JSONObject found=null;for(int j=0;j<ps.length();j++)if(x.getString("positionId").equals(ps.getJSONObject(j).getString("id"))){found=ps.getJSONObject(j);break;}if(found!=null)closeAt(found,price,now,x.optString("reason","Closed"));}}if(changed){book.put("pending",next);save(true);}}
 public static synchronized String open(int pair,boolean isLong,double percent,double leverage,String costs){return queueOpen(pair,isLong,percent,Double.NaN,leverage,costs);}
 public static synchronized String openDollars(int pair,boolean isLong,double amount,double leverage,String costs){return queueOpen(pair,isLong,0,amount,leverage,costs);}
 private static String queueOpen(int pair,boolean isLong,double percent,double exactAmount,double leverage,String costs){try{book();long now=System.currentTimeMillis();if(pair<0||pair>1000||!fresh(pair,now))throw new Exception("Waiting for fresh Gains price");double cash=book.getDouble("cash");boolean exact=!Double.isNaN(exactAmount);if(exact){if(!Double.isFinite(exactAmount)||exactAmount<=0||exactAmount>cash||Math.abs(exactAmount*1e6-Math.rint(exactAmount*1e6))>1e-6)throw new Exception("Invalid dollar collateral or insufficient paper balance");percent=exactAmount/cash*100;}if(!Double.isFinite(percent)||percent<=0||percent>100||!Double.isFinite(leverage)||leverage<minLev(pair)||leverage>maxLev(pair)||Math.abs(leverage*1000-Math.round(leverage*1000))>1e-7)throw new Exception("Invalid percentage or leverage");double amount=exact?exactAmount:Math.floor(cash*percent/100*1e6)/1e6;if(amount<=0)throw new Exception("No available paper collateral. Respawn to $100.");JSONArray q=book.getJSONArray("pending");for(int i=0;i<q.length();i++){JSONObject x=q.getJSONObject(i);if("open".equals(x.optString("action"))&&x.optInt("pair")==pair&&x.optBoolean("long")==isLong&&Math.abs(x.optDouble("percent",-1)-percent)<1e-9&&Math.abs(x.optDouble("lev")-leverage)<1e-9)throw new Exception("Duplicate paper open already pending");}JSONObject c=new JSONObject(costs);validateCost(c);long due=now+PaperExecutionDelay.sample();String id="p"+UUID.randomUUID();q.put(new JSONObject().put("id","q"+UUID.randomUUID()).put("action","open").put("positionId",id).put("pair",pair).put("long",isLong).put("amount",amount).put("percent",percent).put("lev",leverage).put("cost",c).put("submitted",now).put("due",due));book.put("cash",book.getDouble("cash")-amount);save(true);return "PENDING:"+due;}catch(Exception e){return e.getMessage();}}
 private static boolean closing(String id)throws JSONException {
  JSONArray pending=book.getJSONArray("pending");
  for(int i=0;i<pending.length();i++){JSONObject order=pending.getJSONObject(i);if("close".equals(order.optString("action"))&&id.equals(order.optString("positionId")))return true;}
  return false;
 }
 /** 14-period ATR needs 15 consecutive completed, non-placeholder minutes. */
 private static double halfAtr(int pair,long now)throws JSONException {
  TreeMap<Long,JSONObject> candles=map(pair);long start=now/60000*60000-15*60000L;
  double range=0,previous=0;
  for(int i=0;i<15;i++){
   JSONObject bar=candles.get(start+i*60000L);
   if(bar==null||"gap-fill".equals(bar.optString("source")))return 0;
   double hi=bar.getDouble("h"),lo=bar.getDouble("l"),close=bar.getDouble("c");
   if(!Double.isFinite(hi)||!Double.isFinite(lo)||!Double.isFinite(close)||lo<=0||hi<lo)return 0;
   if(i>0)range+=Math.max(hi-lo,Math.max(Math.abs(hi-previous),Math.abs(lo-previous)));
   previous=close;
  }
  return range>0?range/14:0;
 }
 public static synchronized String setExits(String id,String raw){
  try{
   book();
   JSONObject requested=new JSONObject(raw);
   double tp=requested.getDouble("tp"),sl=requested.getDouble("sl"),trail=requested.getDouble("trail"),atr=requested.getDouble("atr");boolean half=requested.optBoolean("half",false);
   for(double value:new double[]{tp,sl,trail,atr})if(!Double.isFinite(value)||value<0)throw new Exception("Invalid exit configuration.");
   if(trail>=100||atr>100)throw new Exception("Invalid trailing percentage or ATR multiplier.");
   JSONArray positions=book.getJSONArray("positions");
   for(int i=0;i<positions.length();i++){
    JSONObject p=positions.getJSONObject(i);
    if(!id.equals(p.getString("id")))continue;
    int pair=p.getInt("pair"),d=p.getBoolean("long")?1:-1;
    double price=priceOf(pair);
    if(!fresh(pair,System.currentTimeMillis())||closing(id))throw new Exception("Position is closing or its price is stale.");
    if(tp>0&&d*(tp-price)<=0||sl>0&&d*(sl-price)>=0)throw new Exception("Take profit and stop loss must be on opposite sides of the current price.");
    JSONObject old=p.optJSONObject("exits");
    double best=old!=null&&old.optDouble("trail")==trail?old.optDouble("best",price):price;
    double chandelier=old!=null&&old.optDouble("atr")==atr?old.optDouble("chandelier",0):0;
    double halfBest=0,halfStop=0,halfBase=0,halfAnchor=0;
    if(half){
     halfAnchor=p.getDouble("entry");
     if(old!=null&&old.optBoolean("half",false)&&old.optDouble("halfStop",0)>0&&old.optDouble("halfBest",0)>0){
      halfBest=old.getDouble("halfBest");halfStop=old.getDouble("halfStop");
      halfBase=old.has("halfBase")?old.getDouble("halfBase"):halfStop-d*.5*Math.max(0,d*(halfBest-halfAnchor));
     }else{
      double initialAtr=halfAtr(pair,System.currentTimeMillis());
      if(!(initialAtr>0))throw new Exception("Half a Chandelier needs 15 consecutive completed one-minute candles (14 ATR ranges). Wait for history to finish loading.");
      halfBest=d>0?Math.max(halfAnchor,price):Math.min(halfAnchor,price);
      halfBase=halfAnchor-d*3*initialAtr;
      halfStop=halfBase+d*.5*Math.max(0,d*(halfBest-halfAnchor));
      if(!Double.isFinite(halfStop)||halfStop<=0||d*(price-halfStop)<=0)throw new Exception("Half a Chandelier cannot set a valid initial stop at this price.");
     }
    }
    p.put("exits",new JSONObject().put("tp",tp).put("sl",sl).put("trail",trail).put("atr",atr).put("half",half).put("best",best).put("chandelier",chandelier).put("halfBest",halfBest).put("halfStop",halfStop).put("halfBase",halfBase).put("halfAnchor",halfAnchor));
    save(true);
    return "OK";
   }
   return "Position already closed.";
  }catch(Exception e){return e.getMessage();}
 }
 private static String exitReason(JSONObject p,double price,long now,TreeMap<Long,JSONObject> candles)throws JSONException{
  JSONObject exits=p.getJSONObject("exits");
  boolean longSide=p.getBoolean("long");
  int d=longSide?1:-1;
  double tp=exits.optDouble("tp",0),sl=exits.optDouble("sl",0),trail=exits.optDouble("trail",0),atr=exits.optDouble("atr",0);
  if(tp>0&&d*(price-tp)>=0)return "Take profit";
  if(sl>0&&d*(price-sl)<=0)return "Stop loss";
  if(trail>0){
   double prevBest=exits.optDouble("best",price),best=longSide?Math.max(prevBest,price):Math.min(prevBest,price);
   if(best!=prevBest){exits.put("best",best);cachedBook=null;}
   if(d*(price-best*(1-d*trail/100))<=0)return "Trailing exit";
  }
  if(exits.optBoolean("half",false)){
   double stop=exits.optDouble("halfStop",0);
   if(stop>0){
    // Absolute formula: base +/- half the new cumulative high/low from entry.
    // A reversal or repeat of an existing extreme cannot drift the stop.
    double anchor=exits.optDouble("halfAnchor",p.getDouble("entry"));
    double oldBest=exits.optDouble("halfBest",anchor);
    double base=exits.has("halfBase")?exits.getDouble("halfBase"):stop-d*.5*Math.max(0,d*(oldBest-anchor));
    double nextBest=longSide?Math.max(anchor,Math.max(oldBest,price)):Math.min(anchor,Math.min(oldBest,price));
    double nextStop=base+d*.5*Math.max(0,d*(nextBest-anchor));
    if(nextStop!=stop||nextBest!=oldBest||!exits.has("halfBase")){
     exits.put("halfAnchor",anchor).put("halfBase",base).put("halfBest",nextBest).put("halfStop",nextStop);
     cachedBook=null;
    }
    if(d*(price-nextStop)<=0)return "Half a Chandelier exit";
   }
  }
  if(atr>0){
   double priorStop=exits.optDouble("chandelier",0);
   if(priorStop>0&&d*(price-priorStop)<=0)return "Chandelier exit";
   long start=now/60000*60000-15*60000L;
   double range=0,extreme=longSide?Double.NEGATIVE_INFINITY:Double.POSITIVE_INFINITY,previous=0;
   for(int i=0;i<15;i++){
    JSONObject bar=candles.get(start+i*60000L);
    if(bar==null||"gap-fill".equals(bar.optString("source")))return null;
    if(i>0){
     double high=bar.getDouble("h"),low=bar.getDouble("l");
     range+=Math.max(high-low,Math.max(Math.abs(high-previous),Math.abs(low-previous)));
     extreme=longSide?Math.max(extreme,high):Math.min(extreme,low);
    }
    previous=bar.getDouble("c");
   }
   double candidate=extreme-d*atr*range/14;
   if(range>0&&candidate>0){
    double prev=exits.optDouble("chandelier",0),stop=prev==0?candidate:longSide?Math.max(prev,candidate):Math.min(prev,candidate);
    if(stop!=prev){exits.put("chandelier",stop);cachedBook=null;}
    if(d*(price-stop)<=0)return "Chandelier exit";
   }
  }
  return null;
 }
 public static synchronized String close(String id){try{book();JSONArray ps=book.getJSONArray("positions");for(int i=0;i<ps.length();i++){JSONObject p=ps.getJSONObject(i);if(id.equals(p.getString("id"))){int pair=p.getInt("pair");if(!fresh(pair,System.currentTimeMillis()))throw new Exception("Waiting for fresh Gains price");return queueClose(p,"Closed",System.currentTimeMillis());}}return "Position already closed";}catch(Exception e){return e.getMessage();}}
 public static synchronized void advancePendingForTests(int pair,double price,long now){try{processPending(pair,price,now);}catch(Exception e){throw new IllegalStateException(e);}}
 public static synchronized void reset(){try{book=new JSONObject("{\"cash\":100,\"positions\":[],\"history\":[],\"pending\":[]}");save(true);}catch(Exception ignored){}}
}
