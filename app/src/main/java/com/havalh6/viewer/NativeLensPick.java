package com.havalh6.viewer;

/** Unprojects a Filament pick using the projection and rigid view at the time of the tap. */
final class NativeLensPick {
    final float[] view = new float[16];
    final double[] projection = new double[16];
    final int width, height;
    private final float centerX, centerY;

    NativeLensPick(int width, int height, float centerX, float centerY) {
        this.width=width;
        this.height=height;
        this.centerX=centerX;
        this.centerY=centerY;
    }

    // A one-pixel lens can disappear if the normalized float rounds down.
    // Scale directly from layout coordinates, then clamp to the last texel.
    static int bufferPixel(float position, int extent, int bufferExtent) {
        int pixel = (int) ((double) position * bufferExtent / extent);
        return Math.max(0, Math.min(bufferExtent - 1, pixel));
    }

    // A depth sample can describe a transparent cover, or have too little
    // precision to resolve a lens. Intersect the pixel ray with the lens triangles.
    float[] ray(float[] fragment) {
        if (fragment==null || fragment.length<2) return null;
        float[] pixel = {fragment[0]+.5f,fragment[1]+.5f,0};
        float[] near = world(pixel);
        pixel[2] = .9999f;
        float[] far = world(pixel);
        if (near==null || far==null) return null;
        return new float[]{near[0],near[1],near[2],far[0],far[1],far[2]};
    }

    float[] world(float[] fragment) {
        if (fragment==null || fragment.length<3 || width<=0 || height<=0) return null;
        // Filament reports GL fragment coordinates. Its public projection excludes setShift.
        double x = 2.0*(fragment[0]/width-centerX);
        double y = 2.0*(fragment[1]/height+centerY-1);
        double depth = 2.0*fragment[2]-1;
        double div = depth*projection[11]-projection[10];
        if (div==0 || projection[0]==0 || projection[5]==0) return null;
        double vz = (projection[14]-depth*projection[15])/div;
        double w = projection[11]*vz+projection[15];
        if (!(w>0)) return null;
        double vx = (x*w-projection[8]*vz-projection[12])/projection[0]-view[12];
        double vy = (y*w-projection[9]*vz-projection[13])/projection[5]-view[13];
        vz -= view[14];
        float[] point = new float[3];
        for (int i=0;i<3;i++) {
            int offset = 4*i;
            point[i]=(float)(view[offset]*vx+view[offset+1]*vy+view[offset+2]*vz);
            if (!Float.isFinite(point[i])) return null;
        }
        return point;
    }
}
