import com.havalh6.viewer.Replay;
import tlc2.value.impl.IntValue;
import tlc2.value.impl.StringValue;
import tlc2.value.impl.TupleValue;
import tlc2.value.impl.Value;

/** TLC module override. Every invocation starts with fresh host-side Android logic. */
public final class NativeTrace {
    public static Value Observe(Value domain, Value history) {
        Value[] events = ((TupleValue)history).elems;
        String[] trace = new String[events.length];
        for (int i = 0; i < events.length; i++) trace[i] = ((StringValue)events[i]).val.toString();
        int[] result = Replay.observe(((StringValue)domain).val.toString(), trace);
        Value[] output = new Value[result.length];
        for (int i = 0; i < result.length; i++) output[i] = IntValue.gen(result[i]);
        return new TupleValue(output);
    }
}
