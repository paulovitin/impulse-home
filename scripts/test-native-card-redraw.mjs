import assert from 'node:assert/strict';
import {readFileSync,mkdtempSync,writeFileSync,rmSync,existsSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {execFileSync} from 'node:child_process';
const source=readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/MainActivity.java',import.meta.url),'utf8');
const clock=readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/NativeDesktopClock.java',import.meta.url),'utf8');
function method(s, heading){
 const start=s.indexOf(heading);
 assert.ok(start>=0,`missing ${heading.trim()}`);
 const indentation=heading.match(/^ */)[0];
 const end=s.indexOf(`\n${indentation}}`,start);
 assert.ok(end>start);
 return s.slice(start,end);
}
function wiring(s,c=clock){
 {
  const type='QuickCardGraphicView';
  const start=s.indexOf('    private final class '+type);
  const body=s.slice(s.indexOf('        void setDescriptor(',start),s.indexOf('\n        }',s.indexOf('        void setDescriptor(',start)));
  assert.match(body,/boolean changed = !descriptor.sameVisuals\(next\)/);
  assert.match(body,/descriptor = next/);
  assert.match(body,/if \(changed\) (?:refreshNow|invalidate)\(\)/);
 }
 assert.ok(s.includes('home.desktop.updateRailClock(clock)'));
 const update=method(c,'    void updateConfig(');
 const guard=update.match(/\bif\s*\(([^;]+)\)\s*return;/);
 assert.ok(guard && guard.index<update.indexOf('invalidate()'), 'clock settings are compared before invalidation');
 assert.deepEqual(new Set(guard[1].split(/\s*&&\s*/).map(term=>term.replace(/\s/g,''))),new Set([
  'nextFace.equals(face)', 'nextFormat.equals(format)', 'nextMarks==simpleMarks', 'nextPlates==flatPlates',
  'nextNumeric==numericDate', 'nextLong==longDate', 'light==this.light', 'accent==this.accent',
 ]),'every clock appearance option must match to reuse the recorded face');
 const drawing=method(c,'    @Override protected void onDraw(');
 assert.match(drawing,/if\s*\(snapshot\s*==\s*null\s*\|\|\s*snapshot\.minute\s*!=\s*minuteAt\(now\)\)\s*refreshSnapshot\(now\)/);
 assert.match(drawing,/if\s*\(pictureDirty\)\s*recordPicture\(\)/);
 const ticker=c.slice(c.indexOf('    private static final class Ticker'));
 const dispatch=method(ticker,'        private void dispatch(');
 assert.match(dispatch,/if\s*\(clock\.runsSweep\(\)\s*\|\|\s*clock\.snapshot\s*==\s*null\s*\|\|\s*clock\.snapshot\.minute\s*!=\s*minute\)\s*clock\.invalidate\(\)/);
 const schedule=method(ticker,'        void schedule(');
 assert.match(schedule,/removeCallbacks\(tick\)[\s\S]+if\s*\(clocks\.isEmpty\(\)\)\s*return;/);
 assert.match(schedule,/postDelayed\(tick,\s*NativeDesktopClockModel\.nextDelay\(System\.currentTimeMillis\(\),\s*seconds\)\)/,
  'the shared scheduler wakes at a wall-time boundary while clocks are visible');
}
wiring(source);
assert.throws(()=>wiring(source,clock.replace(' && accent == this.accent', '')));
assert.throws(()=>wiring(source,clock.replace('snapshot.minute != minuteAt(now)', 'true')));
assert.throws(()=>wiring(source,clock.replace('if (pictureDirty) recordPicture()', 'recordPicture()')));
assert.throws(()=>wiring(source,clock.replace('clock.snapshot.minute != minute', 'true')));
assert.throws(()=>wiring(source,clock.replace('if (clocks.isEmpty()) return;', '')));
assert.throws(()=>wiring(source,clock.replace('postDelayed(tick', 'removeCallbacks(tick')));
assert.throws(()=>wiring(source.replace('if (changed) invalidate();','invalidate();')));
const start=source.indexOf('    private static final class BottomCardDescriptor {');
const end=source.indexOf('\n    /**',start);
const descriptor=source.slice(start,end);
const params=descriptor.match(/BottomCardDescriptor\(([\s\S]*?)\) \{/)[1].split(',').map(s=>s.trim().split(/\s+/)[0]);
const args=params.map(t=>({'String':'"baseline"','int':'1','double':'1.0','boolean':'false','String[]':'new String[]{"a"}'})[t]);
assert.ok(args.every(Boolean));
const program=`import java.lang.reflect.*;
public class CardRedrawCheck {
 static class QuickMenuRow {}
 ${descriptor}
 static BottomCardDescriptor make(){return new BottomCardDescriptor(${args.join(',')});}
 public static void main(String[] args)throws Exception{
  BottomCardDescriptor a=make(),b=make();
  if(!a.sameVisuals(b))throw new AssertionError("equal payload redraws");
  if(a.sameVisuals(null))throw new AssertionError("null payload");
  for(Field f:BottomCardDescriptor.class.getDeclaredFields()){
   if(f.getName().equals("editMenu"))continue;
   f.setAccessible(true);b=make();Object old=f.get(b),next;
   if(f.getType()==String.class)next=old+"changed";
   else if(f.getType()==int.class)next=((Integer)old)+1;
   else if(f.getType()==double.class)next=((Double)old)+1;
   else if(f.getType()==boolean.class)next=!((Boolean)old);
   else if(f.getType()==String[].class)next=new String[]{"changed"};
   else if(f.getType()==int[].class)next=new int[]{7};
   else throw new AssertionError("untested field "+f.getName());
   f.set(b,next);
   if(a.sameVisuals(b))throw new AssertionError("missed "+f.getName());
  }
 }
}`;
const dir=mkdtempSync(join(tmpdir(),'native-card-redraw-'));
const brewJdk='/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home';
const javaHome=process.env.JAVA_HOME || (existsSync(brewJdk) ? brewJdk : '');
const javaBin=name=>javaHome ? join(javaHome,'bin',name) : name;
try{
 function run(text){writeFileSync(join(dir,'CardRedrawCheck.java'),text);execFileSync(javaBin('javac'),[join(dir,'CardRedrawCheck.java')]);execFileSync(javaBin('java'),['-cp',dir,'CardRedrawCheck'],{stdio:'pipe'});}
 run(program);
 assert.throws(()=>run(program.replace('&& java.util.Objects.equals(primary, other.primary)','&& true')));
}finally{rmSync(dir,{recursive:true,force:true});}
console.log('PASS native redraw: equal/changed/all descriptor fields, clock ticks, wiring + negative controls');
