package com.havalh6.viewer;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Read-only subset of the LevelDB formats used by Chromium DOM storage. Reads the live
 * files in CURRENT's version set, resolves updates and tombstones by sequence number,
 * and retains only requested keys. No native database restart or file lock is needed
 * because this APK never starts the previous viewer.
 */
final class LegacyLevelDb {
    private static final int MAX_BLOCK = 4 * 1024 * 1024;
    private int remaining = 32 * 1024 * 1024;
    private int inflated = 64 * 1024 * 1024;
    private final Set<Long> tables = new HashSet<>();
    private final Map<String,byte[][]> wanted;
    private final Map<String,byte[]> result = new HashMap<>();
    private final Map<String,Long> latest = new HashMap<>();
    private long firstLog, previousLog;

    private LegacyLevelDb(Map<String,byte[][]> keys) { wanted = keys; }

    static Map<String,byte[]> read(File dir,Map<String,byte[][]> keys) throws IOException {
        LegacyLevelDb reader = new LegacyLevelDb(keys);
        try {
            String name = new String(reader.file(dir,"CURRENT"),StandardCharsets.US_ASCII).trim();
            check(name.matches("MANIFEST-[0-9]+"));
            reader.journal(reader.file(dir,name),true);
            String[] files = dir.list();
            check(files!=null);
            for (String f : files) {
                if (!f.matches("[0-9]+\\.(log|ldb|sst)")) continue;
                long number = Long.parseLong(f.substring(0,f.indexOf('.')));
                if (f.endsWith(".log")) {
                    if (number>=reader.firstLog || number==reader.previousLog) reader.journal(reader.file(dir,f),false);
                } else if (reader.tables.remove(number)) reader.table(reader.file(dir,f));
            }
            check(reader.tables.isEmpty());
            return reader.result;
        } catch (BufferUnderflowException | IndexOutOfBoundsException | IllegalArgumentException e) {
            throw new IOException("Corrupt viewer preferences",e);
        }
    }

    private byte[] file(File dir,String name) throws IOException {
        File f = new File(dir,name);
        long size = f.length();
        check(f.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile()) && size<=remaining);
        remaining -= (int)size;
        byte[] data = new byte[(int)size];
        try (DataInputStream stream = new DataInputStream(new FileInputStream(f))) {
            stream.readFully(data);
        }
        return data;
    }

    private static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid or oversized viewer preferences");
    }

    private static ByteBuffer buffer(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static long number(ByteBuffer b) throws IOException {
        long value = 0;
        for (int shift=0;shift<63;shift+=7) {
            int next = b.get() & 255;
            value |= (long)(next & 127) << shift;
            if (next<128) return value;
        }
        throw new IOException("Invalid LevelDB number");
    }

    private static int length(ByteBuffer b) throws IOException {
        long size = number(b);
        check(size<=MAX_BLOCK && size<=b.remaining());
        return (int)size;
    }

    private static byte[] bytes(ByteBuffer b) throws IOException {
        byte[] result = new byte[length(b)];
        b.get(result);
        return result;
    }

    // LevelDB stores masked CRC32C, which is not the IEEE CRC32 in Android 9's java.util.zip.
    private static final int[] CRC = new int[256];
    static {
        for (int i=0;i<256;i++) {
            int c = i;
            for (int bit=0;bit<8;bit++) c = (c>>>1) ^ ((c&1)==0 ? 0 : 0x82f63b78);
            CRC[i] = c;
        }
    }

    private static void verify(byte[] data,int pos,int size,int expected) throws IOException {
        int c = -1;
        for (int i=pos;i<pos+size;i++) c = CRC[(c^data[i])&255]^(c>>>8);
        check(Integer.rotateRight(~c,15)+0xa282ead8==expected);
    }

    private void journal(byte[] data,boolean manifest) throws IOException {
        ByteBuffer input = buffer(data);
        ByteArrayOutputStream fragments = new ByteArrayOutputStream();
        while (input.remaining()>=7) {
            int space = 32768 - input.position()%32768;
            if (space<7) { input.position(input.position()+space); continue; }
            int crc = input.getInt(), size = input.getShort() & 65535, type = input.get() & 255;
            if (type==0 && size==0) { input.position(Math.min(input.limit(),input.position()+space-7)); continue; }
            if (size>input.remaining()) break; // A final write may be incomplete after process death.
            check(size<=space-7 && type>=1 && type<=4);
            verify(data,input.position()-1,size+1,crc);
            if (type==1 || type==2) fragments.reset();
            check(fragments.size()+size<=MAX_BLOCK);
            fragments.write(data,input.position(),size);
            input.position(input.position()+size);
            if (type==1 || type==4) {
                ByteBuffer record = buffer(fragments.toByteArray());
                if (manifest) edit(record); else batch(record);
                fragments.reset();
            }
        }
    }

    private void edit(ByteBuffer b) throws IOException {
        while (b.hasRemaining()) {
            switch ((int)number(b)) {
                case 1: bytes(b); break; // Comparator
                case 2: firstLog = number(b); break;
                case 3: case 4: number(b); break;
                case 5: number(b); bytes(b); break;
                case 6: number(b); tables.remove(number(b)); break;
                case 7: number(b); tables.add(number(b)); number(b); bytes(b); bytes(b); break;
                case 9: previousLog = number(b); break;
                default: throw new IOException("Unsupported LevelDB version edit");
            }
        }
    }

    private void batch(ByteBuffer b) throws IOException {
        long sequence = b.getLong();
        int count = b.getInt();
        check(sequence>=0 && count>=0 && count<=b.remaining()/2);
        for (int i=0;i<count;i++) {
            int type = b.get() & 255;
            check(type<=1);
            byte[] key = bytes(b);
            retain(key,sequence+i,type==0 ? null : bytes(b));
        }
        check(!b.hasRemaining());
    }

    private void retain(byte[] key,long sequence,byte[] value) {
        if (key.length>256) return;
        for (Map.Entry<String,byte[][]> item : wanted.entrySet()) {
            if (!Arrays.equals(key,item.getValue()[0]) && !Arrays.equals(key,item.getValue()[1])) continue;
            String name = item.getKey();
            Long prior = latest.get(name);
            if (prior==null || sequence>prior) {
                latest.put(name,sequence);
                if (value==null) result.remove(name); else result.put(name,value);
            }
            return;
        }
    }

    private void table(byte[] data) throws IOException {
        ByteBuffer footer = buffer(data);
        check(data.length>=48 && footer.getLong(data.length-8)==0xdb4775248b80fb57L);
        footer.position(data.length-48);
        number(footer);
        number(footer);
        block(data,footer,true);
    }

    // LevelDB uses raw Snappy blocks. The JVM fixture library relies on Unsafe fields
    // absent on Android 9. Confine this reader to the verified block, excluding its trailer.
    static byte[] decodeSnappy(byte[] file, int start, int size, int budget) throws IOException {
        check(start >= 0 && size >= 0 && start <= file.length - size);
        ByteBuffer input = ByteBuffer.wrap(file, start, size);
        try {
            long length = number(input);
            check(input.position() - start <= 5 && length >= 4 && length <= MAX_BLOCK && length <= budget);
            byte[] output = new byte[(int) length];
            int written = 0;
            while (input.hasRemaining()) {
                int tag = input.get() & 255;
                int kind = tag & 3;
                int count = (tag >>> 2) + 1;
                if (kind == 0) {
                    if (count > 60) {
                        long extended = littleEndian(input, count - 60) + 1;
                        check(extended <= output.length - written);
                        count = (int) extended;
                    }
                    check(count <= output.length - written);
                    input.get(output, written, count);
                } else {
                    long distance;
                    if (kind == 1) {
                        count = 4 + ((tag >>> 2) & 7);
                        distance = ((tag & 0xe0) << 3) | (input.get() & 255);
                    } else {
                        distance = littleEndian(input, kind == 2 ? 2 : 4);
                    }
                    check(distance > 0 && distance <= written && count <= output.length - written);
                    // Repetitions can refer to bytes produced earlier by this same copy.
                    for (int i = 0; i < count; i++) output[written + i] = output[written + i - (int) distance];
                }
                written += count;
            }
            check(written == output.length);
            return output;
        } catch (BufferUnderflowException truncated) {
            throw new IOException("Truncated preference block", truncated);
        }
    }

    private static long littleEndian(ByteBuffer input, int bytes) {
        long value = 0;
        for (int i = 0; i < bytes; i++) value |= (input.get() & 255L) << (8 * i);
        return value;
    }

    private void block(byte[] file,ByteBuffer handle,boolean index) throws IOException {
        long offset = number(handle), size = number(handle);
        check(size<=MAX_BLOCK && offset<=file.length-size-5);
        int start = (int)offset, end = start+(int)size;
        verify(file,start,(int)size+1,buffer(file).getInt(end+1));
        byte[] block;
        if (file[end]==1) {
            block = decodeSnappy(file, start, (int) size, inflated);
        } else {
            check(file[end]==0 && size>=4 && size<=inflated);
            block = Arrays.copyOfRange(file,start,end);
        }
        inflated -= block.length;
        ByteBuffer b = buffer(block);
        int restarts = b.getInt(block.length-4);
        check(restarts>0 && restarts<block.length/4);
        b.limit(block.length-4*(restarts+1));
        byte[] key = new byte[0];
        while (b.hasRemaining()) {
            long shared = number(b);
            int tail = length(b), valueSize = length(b);
            check(shared<=key.length && shared+tail<=65536 && tail+valueSize<=b.remaining());
            key = Arrays.copyOf(key,(int)shared+tail);
            b.get(key,(int)shared,tail);
            byte[] value = new byte[valueSize];
            b.get(value);
            if (index) block(file,buffer(value),false);
            else {
                check(key.length>=8);
                long tag = buffer(key).getLong(key.length-8);
                check((tag & 255)<=1);
                retain(Arrays.copyOf(key,key.length-8),tag>>>8,(tag&255)==0 ? null : value);
            }
        }
    }
}
