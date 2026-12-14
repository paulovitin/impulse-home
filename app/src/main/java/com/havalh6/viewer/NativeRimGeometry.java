package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Measures imported triangle meshes in the catalog's radius-one rim frame. */
final class NativeRimGeometry {
    static final int MAX_VERTICES = 200_000;
    static final int MAX_TRIANGLES = 350_000;
    private static final int MAX_PRIMITIVES = 512;
    private static final int MAX_RAY_WORK = 6_000_000;
    private static final int GRID = 24;
    private static final int RAYS = 48;
    private static final double[] FRACTIONS = {.99, .97, .95, .92, .88, .84, .80};

    private static final class Primitive {
        final float[] xyz;
        final int[] indices;
        final boolean doubleSided;
        final double[] world;

        Primitive(float[] xyz,int[] indices,boolean doubleSided,double[] world) {
            this.xyz = xyz;
            this.indices = indices;
            this.doubleSided = doubleSided;
            this.world = world.clone();
        }
    }

    private final List<Primitive> primitives = new ArrayList<>();
    private final double[] min = {Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
    private final double[] max = {Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
    private int vertices, triangles, largestPrimitive;

    /** The caller retains ownership of positions and indices and keeps them immutable until finish. */
    void add(float[] xyz,int[] indices,boolean doubleSided,double[] worldMatrix,float[] bounds) {
        if (xyz==null || xyz.length==0 || xyz.length%3!=0) throw new IllegalArgumentException("Invalid rim positions");
        int count = xyz.length/3;
        int corners = indices==null ? count : indices.length;
        if (corners==0 || corners%3!=0) throw new IllegalArgumentException("Invalid rim triangles");
        if (count>MAX_VERTICES-vertices || corners/3>MAX_TRIANGLES-triangles || primitives.size()>=MAX_PRIMITIVES)
            throw new IllegalArgumentException("Rim geometry exceeds the import budget");
        if (worldMatrix==null || worldMatrix.length!=16 || worldMatrix[3]!=0
                || worldMatrix[7]!=0 || worldMatrix[11]!=0 || worldMatrix[15]!=1)
            throw new IllegalArgumentException("Invalid rim node matrix");
        for (double value : worldMatrix) {
            if (!finite(value)) throw new IllegalArgumentException("Nonfinite rim node matrix");
        }
        if (indices!=null) {
            for (int index : indices) {
                if (index<0 || index>=count) throw new IllegalArgumentException("Invalid rim index");
            }
        }
        if (bounds!=null) {
            if (bounds.length!=6) throw new IllegalArgumentException("Invalid rim bounds");
            for (int axis=0;axis<3;axis++) {
                if (!finite(bounds[axis]) || !finite(bounds[axis+3]) || bounds[axis]>bounds[axis+3])
                    throw new IllegalArgumentException("Invalid rim bounds");
            }
        }
        float[] local = bounds!=null ? bounds : new float[]{Float.POSITIVE_INFINITY,Float.POSITIVE_INFINITY,
                Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,Float.NEGATIVE_INFINITY,Float.NEGATIVE_INFINITY};
        for (int i=0;i<xyz.length;i+=3) {
            for (int axis=0;axis<3;axis++) {
                float value = xyz[i+axis];
                if (!finite(value)) throw new IllegalArgumentException("Nonfinite rim position");
                if (bounds==null) {
                    local[axis] = Math.min(local[axis],value);
                    local[axis+3] = Math.max(local[axis+3],value);
                }
            }
        }

        // Three's Box3 transforms each local accessor AABB before combining the meshes.
        double[] low = min.clone(), high = max.clone();
        for (int corner=0;corner<8;corner++) {
            double x = local[(corner&1)==0 ? 0 : 3];
            double y = local[(corner&2)==0 ? 1 : 4];
            double z = local[(corner&4)==0 ? 2 : 5];
            for (int axis=0;axis<3;axis++) {
                double value = coordinate(worldMatrix,axis,x,y,z);
                if (!finite(value)) throw new IllegalArgumentException("Nonfinite rim bounds");
                low[axis] = Math.min(low[axis],value);
                high[axis] = Math.max(high[axis],value);
            }
        }
        System.arraycopy(low,0,min,0,3);
        System.arraycopy(high,0,max,0,3);
        primitives.add(new Primitive(xyz,indices,doubleSided,worldMatrix));
        vertices += count;
        triangles += corners/3;
        largestPrimitive = Math.max(largestPrimitive,xyz.length);
    }

    NativeRimFit.WheelProfile finish() {
        if (primitives.isEmpty()) throw new IllegalArgumentException("No rim triangles");
        double[] normalization = normalization();
        double[] composed = new double[16];
        float[] scratch = new float[largestPrimitive];
        double minZ = Double.POSITIVE_INFINITY, radius = 0;
        for (Primitive primitive : primitives) {
            transform(primitive,normalization,composed,scratch);
            for (int i=0;i<primitive.xyz.length;i+=3) {
                minZ = Math.min(minZ,scratch[i+2]);
                radius = Math.max(radius,Math.hypot(scratch[i],scratch[i+1]));
            }
        }
        float[] lipDepth = new float[vertices];
        int lipCount = 0;
        RayGrid rays = new RayGrid(radius);
        for (Primitive primitive : primitives) {
            transform(primitive,normalization,composed,scratch);
            for (int i=0;i<primitive.xyz.length;i+=3) {
                if (Math.hypot(scratch[i],scratch[i+1])>radius*.85) lipDepth[lipCount++] = scratch[i+2];
            }
            rays.trace(primitive,scratch);
        }
        Arrays.sort(lipDepth,0,lipCount);
        double fallback = lipCount==0 ? minZ : lipDepth[(int)(lipCount*.90)];
        double outerZ = rays.outerFace(radius,fallback);
        float[] matrix = new float[16];
        for (int i=0;i<matrix.length;i++) matrix[i] = toFloat(normalization[i]);
        return new NativeRimFit.WheelProfile(matrix,toFloat(outerZ),toFloat(Math.max(0,(outerZ-minZ)/2)),
                toFloat(finite(rays.hit[0]) ? rays.hit[0] : minZ));
    }

    private double[] normalization() {
        double width = max[0]-min[0], height = max[1]-min[1], depth = max[2]-min[2];
        double xDiff = Math.abs(height-depth), yDiff = Math.abs(width-depth), zDiff = Math.abs(width-height);
        int axle = xDiff<yDiff && xDiff<zDiff ? 0 : yDiff<xDiff && yDiff<zDiff ? 1 : 2;
        int u = (axle+1)%3, v = (axle+2)%3;
        double[] center = new double[3];
        for (int i=0;i<3;i++) center[i] = (max[i]+min[i])/2;
        double radius = 0, sum = 0;
        for (Primitive primitive : primitives) {
            float[] xyz = primitive.xyz;
            double[] world = primitive.world;
            for (int i=0;i<xyz.length;i+=3) {
                double x = xyz[i], y = xyz[i+1], z = xyz[i+2];
                radius = Math.max(radius,Math.hypot(coordinate(world,u,x,y,z)-center[u],
                        coordinate(world,v,x,y,z)-center[v]));
                sum += coordinate(world,axle,x,y,z)-center[axle];
            }
        }
        if (!(radius>=.0001) || !finite(radius) || !finite(sum))
            throw new IllegalArgumentException("Invalid rim radius or transform");

        // Match the Web rotation from X/Y to ±Z, or flip Z around Y. Runout correction is disabled there.
        double s = 1/radius, signed = sum<0 ? -s : s;
        double[] matrix = axle==0 ? new double[]{0,0,signed,0, 0,s,0,0, -signed,0,0,0, 0,0,0,1}
                : axle==1 ? new double[]{s,0,0,0, 0,0,signed,0, 0,-signed,0,0, 0,0,0,1}
                : new double[]{signed,0,0,0, 0,s,0,0, 0,0,signed,0, 0,0,0,1};
        for (int i=0;i<3;i++) {
            matrix[12+i] = -matrix[i]*center[0]-matrix[4+i]*center[1]-matrix[8+i]*center[2];
        }
        return matrix;
    }

    private static void transform(Primitive primitive,double[] normalization,double[] composed,float[] output) {
        double[] world = primitive.world;
        for (int column=0;column<16;column+=4) {
            for (int axis=0;axis<3;axis++) {
                composed[column+axis] = normalization[axis]*world[column]+normalization[4+axis]*world[column+1]
                        +normalization[8+axis]*world[column+2]+normalization[12+axis]*world[column+3];
            }
        }
        float[] xyz = primitive.xyz;
        for (int i=0;i<xyz.length;i+=3) {
            for (int axis=0;axis<3;axis++) {
                output[i+axis] = toFloat(coordinate(composed,axis,xyz[i],xyz[i+1],xyz[i+2]));
            }
        }
    }

    private static double coordinate(double[] matrix,int row,double x,double y,double z) {
        return matrix[row]*x+matrix[4+row]*y+matrix[8+row]*z+matrix[12+row];
    }

    private static float toFloat(double value) {
        float f = (float)value;
        if (!finite(f)) throw new IllegalArgumentException("Nonfinite normalized rim geometry");
        return f;
    }

    private static boolean finite(double value) { return !Double.isNaN(value) && !Double.isInfinite(value); }

    /** Bin fixed ray origins in XY so fine triangles only test nearby samples. */
    private static final class RayGrid {
        final double[] hit = new double[1+FRACTIONS.length*RAYS];
        final double[] x = new double[hit.length], y = new double[hit.length];
        final int[] head = new int[GRID*GRID], next = new int[hit.length];
        final double radius;
        int work = MAX_RAY_WORK;

        RayGrid(double radius) {
            if (!(radius>0) || !finite(radius)) throw new IllegalArgumentException("Invalid normalized rim radius");
            this.radius = radius;
            Arrays.fill(hit,Double.NEGATIVE_INFINITY);
            Arrays.fill(head,-1);
            insert(0,0,0);
            for (int band=0;band<FRACTIONS.length;band++) {
                double r = radius*FRACTIONS[band];
                for (int i=0;i<RAYS;i++) {
                    double angle = i*2*Math.PI/RAYS;
                    insert(1+band*RAYS+i,r*Math.cos(angle),r*Math.sin(angle));
                }
            }
        }

        private int cell(double value) {
            return Math.max(0,Math.min(GRID-1,(int)Math.floor((value/radius+1)*GRID/2)));
        }

        private void insert(int ray,double px,double py) {
            x[ray] = px;
            y[ray] = py;
            int cell = cell(py)*GRID+cell(px);
            next[ray] = head[cell];
            head[cell] = ray;
        }

        void trace(Primitive primitive,float[] points) {
            int[] indices = primitive.indices;
            int count = indices==null ? primitive.xyz.length/3 : indices.length;
            for (int i=0;i<count;i+=3) {
                int a = 3*(indices==null ? i : indices[i]);
                int b = 3*(indices==null ? i+1 : indices[i+1]);
                int c = 3*(indices==null ? i+2 : indices[i+2]);
                double ax = points[a], ay = points[a+1], az = points[a+2];
                double bx = points[b]-ax, by = points[b+1]-ay, cx = points[c]-ax, cy = points[c+1]-ay;
                double det = bx*cy-by*cx;
                if (det==0 || (!primitive.doubleSided && det<0)) continue;
                double dzB = points[b+2]-az, dzC = points[c+2]-az;
                int left = cell(Math.min(ax,Math.min(points[b],points[c])));
                int right = cell(Math.max(ax,Math.max(points[b],points[c])));
                int top = cell(Math.min(ay,Math.min(points[b+1],points[c+1])));
                int bottom = cell(Math.max(ay,Math.max(points[b+1],points[c+1])));
                work -= (right-left+1)*(bottom-top+1);
                if (work<0) throw new IllegalArgumentException("Rim ray work exceeds the import budget");
                for (int row=top;row<=bottom;row++) {
                    for (int col=left;col<=right;col++) {
                        for (int ray=head[row*GRID+col];ray>=0;ray=next[ray]) {
                            if (--work<0) throw new IllegalArgumentException("Rim ray work exceeds the import budget");
                            double dx = x[ray]-ax, dy = y[ray]-ay;
                            double u = (dx*cy-dy*cx)/det, v = (bx*dy-by*dx)/det;
                            if (u < -1e-10 || v < -1e-10 || u+v > 1+1e-10) continue;
                            double z = az+u*dzB+v*dzC;
                            if (z<=10 && z>hit[ray]) hit[ray] = z;
                        }
                    }
                }
            }
        }

        double outerFace(double radius,double fallback) {
            double[] found = new double[RAYS];
            for (int band=0;band<FRACTIONS.length;band++) {
                int count = 0;
                for (int ray=1+band*RAYS;ray<1+(band+1)*RAYS;ray++) {
                    if (finite(hit[ray])) found[count++] = hit[ray];
                }
                if (count<RAYS*.5) continue;
                Arrays.sort(found,0,count);
                double median = found[count/2];
                int close = 0;
                for (int i=0;i<count;i++) if (Math.abs(found[i]-median)<radius*.02) close++;
                if (close>=count*.6) return Math.max(fallback,median);
            }
            return fallback;
        }
    }
}
