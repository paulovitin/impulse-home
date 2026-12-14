package com.havalh6.viewer;

import android.util.Base64;

import com.google.android.filament.Engine;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.zip.GZIPInputStream;

final class NativeSceneGtRunningLights {
    private static final float INTENSITY = 4.8f;
    static final int OFF = 0;
    static final int WHITE = 1;
    static final int AMBER = 2;

    private final Material material;
    private final MaterialInstance effect;
    private final MaterialInstance original;
    private final int entity;
    private final int primitive;

    NativeSceneGtRunningLights(Engine engine, int entity, int primitive, MaterialInstance original)
            throws IOException {
        this.entity = entity;
        this.primitive = primitive;
        this.original = original;
        RenderableManager manager = engine.getRenderableManager();
        int renderable = manager.getInstance(entity);
        if (renderable == 0) throw new IOException("Missing GT running light geometry");
        ByteBuffer payload = materialPackage();
        material = new Material.Builder().payload(payload, payload.remaining()).build(engine);
        effect = material.createInstance();
        manager.setMaterialInstanceAt(renderable, primitive, effect);
    }

    boolean covers(int id, int slot) {
        return entity == id && primitive == slot;
    }

    void setCenter(float z) {
        effect.setParameter("centerZ", z);
    }

    void update(int visible, int blinking) {
        emitter("leftEmitter", tone(visible, blinking, NativeSceneState.LEFT));
        emitter("rightEmitter", tone(visible, blinking, NativeSceneState.RIGHT));
    }

    static int tone(int visible, int blinking, int side) {
        if ((visible & side) != 0) return AMBER;
        return NativeSceneState.showRunningLamp(visible, blinking, side) ? WHITE : OFF;
    }

    private void emitter(String parameter, int tone) {
        switch (tone) {
            case WHITE:
                effect.setParameter(parameter, 0.77f * INTENSITY, 0.90f * INTENSITY, INTENSITY);
                break;
            case AMBER:
                effect.setParameter(parameter, INTENSITY, 0.28f * INTENSITY, 0.015f * INTENSITY);
                break;
            default:
                effect.setParameter(parameter, 0f, 0f, 0f);
        }
    }

    void release(Engine engine) {
        RenderableManager manager = engine.getRenderableManager();
        int renderable = manager.getInstance(entity);
        if (renderable != 0) manager.setMaterialInstanceAt(renderable, primitive, original);
        engine.destroyMaterialInstance(effect);
        engine.destroyMaterial(material);
    }

    private static ByteBuffer materialPackage() throws IOException {
        byte[] compressed = Base64.decode(PACKAGE, Base64.DEFAULT);
        ByteBuffer payload = ByteBuffer.allocateDirect(BINARY_SIZE);
        try (GZIPInputStream stream = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = stream.read(buffer)) != -1) payload.put(buffer, 0, count);
        }
        if (payload.hasRemaining()) throw new IOException("Incomplete GT running light material");
        payload.flip();
        return payload;
    }

    /*
     * The GT front running lamps are one Draco primitive. This material splits
     * their emissive colors across the vehicle's longitudinal center plane so
     * the original geometry can stay intact.
     *
     * Source for Filament 1.56.0 matc:
     * material {
     *   name : "GT front running lights",
     *   shadingModel : lit,
     *   doubleSided : true,
     *   parameters : [
     *     { type : float, name : centerZ },
     *     { type : float3, name : leftEmitter },
     *     { type : float3, name : rightEmitter }
     *   ]
     * }
     * fragment {
     *   void material(inout MaterialInputs material) {
     *     prepareMaterial(material);
     *     material.baseColor = vec4(0.8, 0.8, 0.8, 1.0);
     *     material.roughness = 0.5;
     *     material.metallic = 0.0;
     *     float side = step(materialParams.centerZ, getUserWorldPosition().z);
     *     vec3 color = mix(materialParams.rightEmitter, materialParams.leftEmitter, side);
     *     material.emissive = vec4(color, 0.0);
     *   }
     * }
     *
     * matc -p mobile -a opengl -l 1 -S -V dynamicLighting,skinning,vsm,fog,ssr,stereo
     * gzip -n the compiled .filamat payload, then encode it as Base64.
     */
    static final int BINARY_SIZE = 48744;
    static final String PACKAGE =
            "H4sIAAAAAAAAA+19B3gbx7XuFMYtPXZip8Nx4gASRWPREVpOKBaJCSUqJEU5VhQEJJYiYhCAUUiCitJ7783pvdw4vffe" +
            "nN5777335J1pOzNbAEr2vfe990XfJ2J3ypkzZ86cOfNP2fm5ycXSwtj+IYRQAf4vjE1OsXcMz3hy/9gB9nIevOxdiK20" +
            "GvVOrNWt16v1Y7Fa9dhqp41mJvbPKwIE/h/YPzuhCKCFmSmP+t/gf2zP9CH2vgbP+8sdt1Ut1w6WW+W1NmJJ2L9ltw7h" +
            "lyH1b4jW3JXO5Fq1A8Fe6Gm0xYoPBpcqje5SzZ2vVtyKF4woFMy5PDdYsPo3PbGHM34QOKcEB1Lh02aX7uMudw7VqyuN" +
            "Fg/a06i7bf2O9zdazVWQjQ4i7fJas+a2nFKz0a52qo16GxHqBXbK9WNQXwgb8sKq9Up12W2P1SuHXSFich101hRw4RpF" +
            "z6+WK40No+wZntYoearV2HRrc+5yo1XRwVQEGwlVyclSu9PqLne6LRdK1IG8oP3lJiKneYHVpdrE1F5ETjdD5pvucrdW" +
            "biFyhs7dLjcQOXN6Zp7LdoLJEVEm7rPED6JcUQjhf3kQ4aoElWZ/T+N/T+d/z+B/z2S1PzA7zuidoZsYQdBBFrYLnpvd" +
            "9uo4yBrkC/LDMsWabJ493ZUVtzW7stJ2O1wpDw3Sjfl5rdR42nw5MDmzx1P3if1zC97LzNTknPcyPXd43Mszf3hywozR" +
            "1OYnF/TLwvyBaS/Z/HhqzHuZtV72H/JIk4OzcweVYE7n/RGhucmFeY/oxPShQyrB22fOXz/9h+edPTG2TyfYb7K9YL7M" +
            "zU7rOozdXcSwtmKtNjZ2cF6nHFv0bMKznnnzS+b2LXjvn7x65pLZCWF0ROIFo5oHJ+bHdemXTi6Uxqcnbv0ChM6DvBes" +
            "u602dKFYOpmMuW0k9DWm2mzRbXXczel6s9tpH0fr7nI6ttFo1SoHQM/LtVEWkhEhB2VfHEUnRhWVg25rzq1X3FYZzMdE" +
            "uVM+jtbKHZkBOs3a/kbFrUFZrermKItK+6JEMSpBFSwl17eFcuuY2xlvdOsdEbpSKx9rj6+W63XohiKowQ3LdGUUrdQa" +
            "5U6s23ZbjAXJc8uF93W3cqRwdBRdUF0BLldi8wen5xZL43Oz8/Ol8dkD8wtjBxZK0xMlB10A0dW6G50ilsugC6Cu1RW0" +
            "zDpJjPEAKaam95b2j11amuZpxyfnY7ujiQzmJDuQk2xspVxru5KLpUajptg4OHsY9GtxrjS/b2wCng7Pzt1tbG720IGJ" +
            "fkxlBzOVHMhUMuYYYtkzNn63yQMTpanJsYVDc5OlmcnFyZk+LCQHs5AZyEIm5iRTmWDjTM3NXjo5U9pzaIr1y32T03v3" +
            "LfThJTOYl9xAXnKRbTQxuecQ/J2emxxfmJ49MDbDG2v28P6xg32Yyg1mKj+QqfwApqSgFqfnD43NTF82xvjrw1N+ME+p" +
            "gTylInmCJAvMdE5eylVoYWxuLxg2rdJ9OEsN5qwwkLNCLBXUpfmFybnJ2dLkPSYh7aED/fSoMJiJ4kAmirF0CBP7SnvG" +
            "oE8PZKHo2WlvWD+ubaxvTB9FtXKv0e3E252Kk0kmYl3h7MRsB+44Ctj8WAX+HAkzhWB5T0g7rfJHFmP5anIYWa+6G2yo" +
            "OMzGDGMUMQaYRUhixSzXqs3QCEVsHBKE5jBKOZI56i8okI2NN4dVrMUhH38Y1YVWud5mFeJhKR4GTdFpNWpq1OpU11zv" +
            "2V1rNlplGBSrbVeSYaUs8DRqVGvUumIY5iRrjWPVZRjGoXKQtzMPz254lGrmNbdS7a41Y6LMWqOyp1pu+4Nb7kqrvMzK" +
            "mWlU/Dk5dVCA6nq5U11327JQkRO8+1lwOabKrf3Verd9wC23VFQdnqPilqH1W+UpHeBugvMPbrWfM3fdSSb9gXXXrbTH" +
            "as3VsvQR/AnKjXnmXYPO371brlU7PZgpTFaOuRNV1i+WA6WUG3tgiiG8k7ZV80xsS/i5OrTL3aYVfzDraXy+p/0WS4Ir" +
            "fFLBnZxL7+FnAKYGM921aj2MOYiba3SPrcI8qj1bd2fcdbPCnBk2s9h3pHh0VLh0nI2JastdFqpj02uWKxWQTNJXT8F7" +
            "o9ZoTcPssg7eX8+Xot1VaigmPNB8YzC1rHfLrJgweVQUD+WamIwFNK/dZj0EdE/E6wYSvarcXi5X3Hloyo6PtIwKEuR0" +
            "DgJXa0ut8hxjzeolrJb9GRd01ttrk6CTdbce6EQQNeE2O6uSbiCSTzP31EBJ59xK19cGXca8YFLp6EKv6cqWW2kcm1Cy" +
            "F/QgZL5TbgWYgPD95c3ZZnmZJ+ZkWVi1DsH7q00j/z5XVLpWa6ysGOHjXWYlgn1CccKVIaRcHs7M4PRSzSA3XYcWYVAD" +
            "VCmKZStNdcs1ss9GWxKIPRBqTPgUA2LDR412G4auZqtxH68fyNBD64Ehw6eUrYXV6vLlrMeFxIVZUAiOMi4QNQ+lVDyl" +
            "7rY7jTUx5hgKDT0lnywG7F87NSenNgEzaMQ5feJSvm7sTZUyST5ir5hDceSAbc/6j/uKk4iUT4cMVMoXYyJTUnlNVIqx" +
            "tWYVCIkkI55zE7MQDI/xWmOZd2vwlID9al1Ues1tr3r4EtMrNnZ1haNVrYuGY7CSuxlGyPERUpjUKGI0ePg6n1mXfHNn" +
            "Fm1V3EymJt1+GppNPqaIcb3k55Irs/C2SlI27VKfmXj/pMGZuT99+Ezdnypy5q6T+Gfy/nhjZt+oVkDw1Y7tlMYTwq+t" +
            "QstESWc7goHstrc6wl3b6tGRcDFuX4LbpWxLfZDEo6kG26Zvu0QT8jVfVNNFE9CNG9Ws0Xm9hj8hlBtqczikIVjzt9xO" +
            "t1XfnvqfEGYXqKl+ySjwMOhpwI7PNkjaEKCyrnUZrcxmZoopbDrOuVsblj1asxNfO5I8GtsRWx/ZTMR2xuLw7oj3nnpP" +
            "ifct9r52JH00kVCFLDfWmt2Oe9g0IIxRXlhHTS2A3UixSB9C1UQk1aRGNntbXu38VfIKGPbyc85UD7QBxHi1zoxWGKro" +
            "2W3BOn8csawi8BVeV1Vep7Eg7CufJMa5dK4YjkkzmY7VgTSjwmLS8eRIcjjG/zgjSSFmHp5iQbu8vwmQ+xWsXdjP1sZm" +
            "wp/Ul7Infja2egmhj+mg4M3uu22ttPq8rPGaLd1wuSaO634xHpzEGgxYI/pI2IQXRn7dLexmGNSoSoFC21ZXqMqVt7oS" +
            "iw+GK7k9N+03a1wH2udYrTQtI6YnErFdMQcKAMvkhmSw0kKy8JEBEvqHirABZhSFiqHJfBGRw9cheExUNiUrKFxSEB2V" +
            "PTOU2KfwlosxrJIlRn39SSiSosnoRMQP0FvQ87CM/URQSjGzKaN1uaYsSimDYY/JFKt60FEa2TTojfiielsjmxHZev2z" +
            "9SKybfXPtmVn8+QYLiU1kBg2N7R3gpgDfc3rVl6JBiE9IjVNxuPG246Qri4RJzkEeYk3+iYGI4egAx0MKf0EasLUpMoX" +
            "lSynfzQkosp8D9+ak7HalIktlduunFdK6ElBGypgze3ATLW67CVwV2rQN8XMSsI1a0tV6Buzy8u1bluBY5mYu1Ztt6vr" +
            "ai7dXnXdulUWD5nzF7hcg7nkOK+QLyCQtFyvthsgsGZPlqEDDLhFrZZVN11vusRTV6orK11f/Ztua9ltdrrlWqC0kKhD" +
            "9eVaea3JZkhilp6UD5WVY/LJrbutY71xGGHdertscTQ/PzbLwJ1Ws1HjMePl5VWwpaswG5OTww2xnj6qw1Kx7rp67bPa" +
            "5yXov+YnkoWv/Ok4nxuqI7R7KcL8a4FGTawVQWPBoeQ4ySLrR+H4+iW7Y8xy2RlShb4Z0glLQKE4dpgATQTCiA/DtEPI" +
            "mxB1SG4/vh3GQASJaKzbkK8P8Tb0xcK9zXYS6LcVYmPgBnmNhNtt6uHhRoHhqHh0AoVw+zDxPlh4BAZuViUUCTcThOPh" +
            "ZgoDFTeDNTZuYeKRWPh2MfBQ7NvGvH1YdwjGHYZth2Ha/bBsH4btNVwQyfYj2NHItUasDT3oh1tH4dUDcGqzR9hotY1S" +
            "D0KnTW2NxqhDsOlQTLo/Fh2JQRuSN5FoUxk1Hh2KQ4ukIWi0j4YPk/bF+pFpHyIdgUT7iITg0X1waF/mUDTalyYckzYG" +
            "wjBk2jCzAXzajgui1GHotA+VDkGjAyi0qbIaizYx6DDsOQxzDsOaQzBmH0YcxIZDMGFDkWxkWOHAyuWU++hSE2OtVrkX" +
            "s7bV9Ukd823Ui0w63l1yY2F7+AaxIixFLLhLUGcUlQzhydtmyNolGjmGOKMxwyHo0DQ+JNxLsz04PJmIeZg1DJaqW2oS" +
            "UaisoeDbQ66NznQy+LXfYeyHYkenHeCFhiHalkMQiWsbZpYpBdggo0Gs4GNuA+ZDreqyanHfYMbS1HkUGLGK8m/GG41W" +
            "xUeJeY2+oLqkqYcmFnqgsehLJ2dgrofYr1RhEgK9ueS5TkY7qVwSwFhocPNniq8fbs897mp7Qvf4eBBzEqPhiGkXYueD" +
            "WnZhsioJHHRb7Sazq+vuQc/CDoTItLE9kjoKU2ZGdCSpQC2JWs6LCgomGEmjOVnvCO2oK7G4r1Z2xlLWKYpkMA2fYpvI" +
            "p2BErR+DVCwKyLKZuHzcxZ5ZUTzXCRShLSyT0o14HeYofmXzMWuCIKM2c+mMqkOEYDmf6QxQtCUbMtc5kj7KSojtCir/" +
            "ie0TSXEikMPsTOtcJoxZU+0tObTXDUFEdB2BLVuGEgqL7YjFkyPZ2EV+IzqywcFk1ilZglDc3IeY98HKPYSEt85yJs5g" +
            "bQPb8wATti45kjRiFHISE1prZNEQCo/LGnF+LCVAVaEqih2Nt3ugu8CSNUC+19bDRSi70TI6X5R1O+EBMDAOgh2Ki1d4" +
            "Mm3AZhwCeOnJpOMJu9lym+WW68k7WtJ24xv4aATbetYBSgnJK41O3KYxbFlZQ7+AUbbaoaqjQOKAYYVE8jm+yyQ17LPV" +
            "CU/f1ULAoYipeqSpi5zbWz0pgFQGG8/otIZ/4V9XMrhdG44ZJazb9s+sSkihfrJ9az4cwn5CWgtruaV/pyw5UL5frYxI" +
            "3UdKTrDXJkcKTEfVH7sTQwazG1s9EuL8HVkO0DBuQEi74zbjvpFQutbDEWIc2VJrg8uSxTWQk4+G6X4P+4daw1sXy55x" +
            "xk3CrpLfUvDCeEf1emm52az1OFqxv9y+PG5DwmyBi6eCWign2wBRo7p0yRk2sdZYkz1zWqLGfNCeMKBXX7HDMRt41lrn" +
            "JeHjFZh/aEUYtryE2mCpQlzWh8GCTCXjAfTaWCdOjjg5oGdG2q+jNvdArj/P6j28OH89vAqIUSsdNweIYDW91uNO89pa" +
            "o77NVhHdK6RtfGsBxtqK2ZX8hjekh4wiTnHERNb1+rLV6IbslB02yJccu4CQVQd7FA1rcr1SZ1JORbFuJkrrIUCUKeq1" +
            "ktRFQQH+OpRS6iFtNtI8W+e4Rj1HtbZaCbkmxCIXMxYa3mM8MpFW45BIUNaw9RNdAS/sGmtsJIM+vdGLOKIF+y3isGW2" +
            "sOWfyJzKmYiHxHFDWyiqocbuOpEUVWHmcDSgqWTvMdStu9TutlbKy+61oXNj3pLaNbb9B6FHVWuQ0q1MTO0tzRxaiHuQ" +
            "v7KYlnMJXj0DXWYalbgPHhoW7j33PCF3Qgxryqngq/lWYdEKbRfsa6Y+i4GeleITdMlwSA15QmPXgJbsZGBl0JTwQNX3" +
            "GLCQAml/V44x9m0R+DmRaYMLlMJhSMfVBh7P9sFYxAeji2JeMWxjzi6u42bVrnH3tsLMTjOKIrwRk64aUHgOvcsjQJSL" +
            "T5MNDqYBolpu5kaPIOGUza9/AAjSTQXopsLopm2Gw8aDIO10gHY6jHbGoh1qqoO0MwHamTDaWVseoRYqSDwbIJ4NI56z" +
            "iIcbrCDxXIB4Lox43iLev8/KHAHC+cBs7oCHdBxc7bXNxVCOeBhTLeHd9wdIhmMcpWLIL7yx6cUJE5nsrsN4wQ+NCaT1" +
            "0GLcitWFddeV+WzLLsYMR1gHVRNBmLhoW7C5uTlsmoZeT72uWKiE6r8TDb4eqVcU4wK1k1s5Pbe6FfQ+WMEQL5PGW4YL" +
            "olObZc6pyb3EEQKVGta7GUXphmkNQK72QG54GZK9vpUEprXX29chYyPfNlyxuI0phK3qhrtmbJrDtluCCQ+LVeKruMuN" +
            "Cj9tONVoTe+ZEbMftk9Y88DeIsbfORAi86LjdquGV8nzCKI8HyYTZeBV2X7+IhwH1SRc/sxt0OLv1pvlZT4DZhsLmp1V" +
            "Q7r8fWQTZJUcKRZzDrh1WT4wiogej0gm04Wik8wmc0FUaDG4AyUSEArbraKYdNfLtS4YMrZxSDoI4XuIYsvsr9zwadMf" +
            "tA8hdjF3pTzuHA64nwKdSyQdc4kELJdwLlJip69sp3mOBJsrheDPcYxIASXtJBuqdbOKjSD+PJwmr/pId124hBIWrQo0" +
            "GLxxCT1Jss61QdZPM3lt0FQS8Mgmrw2yJs1MrNxQ2BDIdwRsN8hD/CT5TxJ+EjJt5ZiZtifS9kTankjb89IumWm3RNot" +
            "kXZLpJUQWMqzpJy9yjFWbmXJKJZ1MbCr4pdvTJVdVdkATYW7c4pOj9NhLMmsPV9W7soZmVNG5i2eeUtn3vJnTtmZ00bm" +
            "DZ55Q2fe8GdOe3GxHbtj8V2+1S+17UgVsSJWYJY7ca9pweSwzsR8b2+dQ4lsaRQtjYg929yyr4ht9its/+0SF8MKN2Yy" +
            "YMsL8NIzqS1xtm0SVgITShaofaiZsxdhKxKw53rKjmcwUbNjGeI3Bb+J4QCmrU5njGxZuyU25KGDTLzCBCEkmghsrB28" +
            "82qDgwabglZuxEmms0425+5KZhPDetEHioizbbtseWkHk7JoDLlFE0hs8LUoSB2Pb4BAd8Y2xEGTDXG+ZIPrhJBDqZDO" +
            "S1GwbmtR0uMaSwXGt89suH+vh74+ekKOx0IB9d4yMRgv1U1csg71SomaehNAb/BpXyFdkU2dhWmNHp7Ky432VLktz7is" +
            "u0Z6OeKzBovvSo6AdLOFVJ7Jke+Ldkay+WS+mNOnfZiCX9HqSI3bTAQKCRBnil1easc3NdoSUlzPLq7JOqBRUE+3UDrp" +
            "iEXWTbanVIxlLJD5JWxlVDymR5yMky2m8syF0m3Fc3uSa67C3AN8/PFys80H67b0BBVc3YYYR/lF4jVlvCpNDQAUMqcH" +
            "iTKOAq0QBa/KcrzMqcjMoRiqwZeKrBgUDDvJhAg+cLwFVWylErGLoVlYd1Pv0HUTlsPB0G6I9+QiOU1IRwQyQiNKShWd" +
            "k+8NUEKvuDV+uI2pBKTfxdIrPjfFqioECvguXuHmAzIkoAuzonURMsJb4DTXWQOQsbcprNxyWeHQZ5TF5+BJXB1o4lqf" +
            "5jQk8zyHBvvDqq87gXJkx2ZL4+xCN9mZvc6tdGe92q4uVZnNC5tKefo1th6zeoHOFkAuA+cDWHZm/NzNZgrqlx5Jp5xi" +
            "qpDgHVjqXsJIvEeaPZPZwDQrXFvH1kO1cKwdbAhWkN5Ry2oX2QdlESEQPuiCFAgvRbcVm3w6TAuY8W2vNRow7rBlQNAM" +
            "h+tHcdg3C1WGQDWbXkrfRlMND/Ly/dS5wPi2gTC/3dhf7DnpcjC4Jt6289/jbQfIXgvedpDmteJtByVgedtLdW81erC7" +
            "vVQ/CX97qb49h3tJnOzi3a/eCrodS+IIl4g/Fhq/5cUvBeJPQAJLatuVlw3cS0vDtJHTC3guakDjsXor0VLdO3LrWY2l" +
            "etBk6J4WsubnN2/ttra1EB8wvNHWYxT5OiQbAs2gYYt4QjsPZiJtO8BA1tw9jS6Mt579MAy1Bgx19SQgr2CD8RoYqum6" +
            "2FUvF2P3zE1MhWFhchAVibwVnOlWS2I5JRNhinvI2SkDMvXh2GAQSwN6BiPzyrLvK7fWGvXqcluzI6FMf4LAjjZx2IHt" +
            "jWYGkx9JYjuTghl3Mo8yCLdBZn6yvC5PloclSIkEW4nIFGmRYjOhHB1+1KkfI+GsZBideJ0DU5xcVIFZKyFwFpkyd1T4" +
            "L+CyyLTqRy7+RObMyzK2FDORKQuijDqfi7KkbMKlmOtBRqOLMP8oKBVpYZJqNco45KcVxqcdVS/CVLdR86j0oMvwGM4W" +
            "SgX0LKrH1BOhqJpSRGand8dy2WwyY4JxEcx6YulXWliikL4jklp2Qy/XsK4cBZwHBM0sHI+ZqqgHvadorVvrVCOtmUxf" +
            "ri25FTluiL1SYfnn/V7VydDx6siW6CKqZ9nCsdn+7lifOms7LJft/ofKY8WczIK9Wpg1xYUkcbU2zHeRoQjGqoEgfp7F" +
            "F8ZgrN1hi1PbWR8zsOFJ7t7r5SqxRCV6cKfVdc0FnZCFIFll/85OxOs6ydZNQlYyzPWbCCFoJyRMHBJkAPvOHE0L2NdT" +
            "7mBGc9VZOSh8fsMpefNwpTrS6zA2xPj3Fw9zAiHTe2tXgd9N8gqwo7wV5JGgH2X7QsZMyO84eSvLwyGC8zGatUgxoViL" +
            "l/OWz+QxF7LjYYffv9IL0KAHO3ZHkLS5yYVJpqL9LMZsWCk5X63ymg7LNooGOnBSh/X6s12qWoW2RkTvUIL//EmUNddc" +
            "GYOpRUz1yCm+ZV8tDJt7AXeEEebYiN5xsis2yRFWSwSGX88Of09VrCB2CmOqpQVlj1hSOqEDlCSpHoqswSueyArSDMhI" +
            "HyqRtNvbnHo4kkd7mFP5vEVyQzTeBhPHZsFxfKWmwnVexqalJMLHR0VCL8t7xaYTVl2dtK/YTHRls8EGcXL+FlHjq6Wq" +
            "Tmgn92Kz3lPOJ5SszWzOx2w+mtkQ7XH86mMN0DbD+b4Me3rk+BTJsTWJHS4SdiXg/hlntCH/gBRi/zibCwC1nVCvkD3Q" +
            "Qgpsj7d0j8pqw6+qrvgOQ7SLELYfi++GGbT/KuBZxLy9WNq3sD0K3/x9WWw8Nj0ZqyCrbRJKIIFBUg9rYRubRzZGjd02" +
            "3kb5MAkqUFvLmW0KkhcCxD0orpTJpgOTTH1vgFokgFTeTvxKZVLu1x+8Y25dXFAmHDNjQczY8R9yDsBeiSvr0+yx3RrR" +
            "tKoz7FHkS1e8DOizxZxuGfNYGsQUuCsCKfjWdpjoeQTEVnejVNVaHJLiedm9QiKo5wX1VNCWF7Sl7spSWjHokBHXYC0z" +
            "w9+Smm+dIuEJ9QILr6XZOmGKbqmd174iMyiK73xmQDO8c5vhRxr11U/R914FbrySSavix2MtjJJ0UlmAPkBiuaEmDTni" +
            "ZIxOJRKYJwV8B0uMtSBf0pix3dE7u2y0kHFgj2Vk/U7ensPbzmxX+7aJdExfvaGVzlJY38lsBcnPWIkq/tsutnjB8mjs" +
            "crndaXt3U4gg82KKtrzdocPvc9D3PEyru87AUHsnmq1LbtIFNuKexK04mWS6bwZ9K47orTm2vsn+xuRhVvGoD7Pm+BKm" +
            "lYUNtOxvQINP+lzpdolEnyvN6VEfnCTu+AxaTmfJPMNdShfAi2B/vRVd/hi5ogvJFSwHjSM3V3G5a7vvZLOZ6Pmcb8YG" +
            "adWEhWOi8936WMstc/0SKJV934rGgXz3sJxAPA8z3hP6yhRBBzKJyJpQW/4zYneYoEGKuMIlHYM5enhq41YYUQSfWgTr" +
            "BQQSKok9BvEFKxEBnTCmzlaEne+UJdiLsbJm+lLVsDqp2AtjqWx21JKnpxkTpb17L1UHxoLnBPZJpGVVAQsHNvcxbluN" +
            "djvA6arX7I26K64laeybv6JbbrlqLwxkH2Y0vJRs5RhSmVtZVdTl5hoFW58MoQqjLltJLutlVz4duxzCLk/wvYppp5BO" +
            "Fgt5Y0GzHq8Me3ijJ4lKFYxtdalrbFYYIJDg6Yh9XilCrjzO89m4hFRxi6X5tWpnFVKNN1otFzxst1IyNnuElL2oH2e8" +
            "4pl9EEfDmV/DN7ju4An4D2Rh+rVTPOp1Wksa6yHS0LjiSfKjR0o+ushiomvrF5E3fEpMe6o0v7xaq4r9quzWOVXoYmOf" +
            "VyjbNdZsbMgV7EXWSllzwwF3ulcEGp80Nndp6Hyl5bahs/gLmTEKUX7SjNHMmjtveumRlFvzq8szjSU3DPs0bJXSqnDh" +
            "WuoXZGyCzwAN7Q1Ru0DrRGBXGvcKgGEZ1aZS/tbyYjS0FQJjcQmK1uWmS4jeP03P6vabYm02AX8WPekqWOC/W7iq1QPi" +
            "cGxxmHq/LyhNU2lsxZD8Sk5XZe2DPcI6binIT1VKM+W1JbfViZs7gzyTp00bn9ZtryfbQlANYJTkW22KaoBt0+4HnUWZ" +
            "B/vsKdcHgYHJ6cRAjZDjlIKG1fC2aq2yWzd57PRGYu0+L4aDx+aQ7g3yIZup2MDXb+hfDduBNePLJLkKpNaLGFZXOQV1" +
            "C7ECi8FOHegLObunVzROZTLiAeCSknlkyQJOpvhoz5CkSGhbGwyBa0DSMBeQedlyj1po9IaXz5zC62FVa41/10HAI73G" +
            "S1GG0oolnaDTa0+tYrv7XyalvEG+udDnRl7oUUmwJVm9GCsnA9phvVjtEvV7C3o7lm0+zRQGlufrtbZy2sOpNrA+oCwg" +
            "kUjULBVAzVJBS32toGZpAzUrZdPZbQBkkEqBPSUw4OkI3KnAifEUJ407QV4/7sSCfLgTC9rS2IO8dVJ/clPcERn6KTI7" +
            "6jJ1FeYy8Ndo6XVO/xdjOi40EjsYM9aZBR/f7ZgfbRFJlrq1JbYi2W3PBD6AE367qS8NL1wgTxylcGvr7TXft5Fq5Z5Z" +
            "clfcSxj4zI0Vnor8bI39DeDjSAtSAiPtI7kM/wxO20oZ/CoLF+t8k50hNe9q8z7cMBOIjxumpKlO+3mbF7xjaUvDscgm" +
            "NTfNLqy6fIOxHnXqbI2pFTY+tat1ldzYZhv3qOzwCLJJW5Mj+mxRMu5l3BFbShgzFN/9O2G8Qgf32QlxSCXqgjFjeh92" +
            "ZZra13zMO3OuW2dEtV3y6IipVKLjpjiSFd0snnMMxP27wGxoYViUP9yn+NBW865zDyoN693AoL6Te7nlunWeZK7cs+5E" +
            "archRN5c6g+erFd8gQzDConorocS4cHWmZpwi2KA/QG7YsSFWJc+ViXMmgQthHEDqLQTpn3w2wW/PTChypTDNz1sH9tM" +
            "OcX+V4SnExEXa0ZYiRTMjJmE6hPV9uXC4pgDSpFtpWB/FTQqHjU0yhLY0GixyMBE+HvNodHtEomGRjkzCpEsbg8aLZrQ" +
            "aC7LBAB/FTQqHqOgUZZcQqOsbRU0yppNQ6OpdKa4XWiUpRUuHL89gfXucXF1s77gUaLxzDsJ3kYWehQt/CIyMH1VrjLH" +
            "Wi5zcy5jCxrco5EBC+D/xf1H9IyrpeURMbZ90rplWn0kKjQrcywdDUDKcyiqyMv48THvhW8q9d62rLcNGG6G7SJ3xRzr" +
            "BoDBY6KhQU3rWri69WaPkgOMla+htj1implObtw0KswuxxAiCa2z10ZSVeWb7eD3sSFWn1PufFC5LKsihtaBlxsalSgV" +
            "s4XBI+e2xs2IAVPW2xy1B6eNGGKVMQCmbeXzunBUA9SNA20i1LxHIbodvbmQVBa+2MCvXY/3vQJ6rWwqechoOWy4vmoG" +
            "at2Y4e3RlDcF8J2MQq1ZZIAgGOqw0K0NX4M7ybw8w5yJe6XEOR/QSWS/YWUaPUaLXm6yj/P6cRqcIBslhgVtdjWqPkSm" +
            "b5x3SwfHp0ozjY1rVXBmSksB7Lsmjetv7WTmNX8X+eMs0Q24WoDz7V0oYOTy3CGVlW9Au4hT8xZPmLxj+gs8I77LeJ1k" +
            "MW9EW/TZSYK0pxo8KVcFXtYucf6FP6dEQ+rrbfmsEzKzuakX2vNCe9KNafBzSYp7ftutffNLzPxCEb80V5wb3ymzWsnZ" +
            "3J5lgIqDMequs714IhmDeDxh2YKXQ9xyh2WQbHU3FEtpYbHFEky7M7KZ4FrLpuhGmMq3HpmvF5Kvl/DVVmWOyztNOG1o" +
            "zu6GOE3Ad7jEWagIlIeBkzaZ9RAyPUZm3U+mJwINMl22Y8sTFP9Qlh3inTlqd9di8j5Ro2xlB3lLyDuMu+xw2PrIZiKI" +
            "tXPdNDYTJ1Peoqu0g0zzQ7qp7KE2zsmOLAFX/GgJExn7NOKGOPnPaSeCrHLsyWa2F8ZsOoTZlHMKzPpOWBns9mx2U04Y" +
            "u5lw2frOuXLs1s9uJnkq7GbMlZsQ6fYku5lkGLu5cOn62c2HsJstngq7OXMTcYh0FbvZoh52WDJ+A04uldWDMbfWcT5/" +
            "m5iemxxfmJ49MDYzPODjDOqbDMPy0wcVd7PPOKKizI059o64QH2jsQte2NGRkKmzHtMG5pazYSmZ0BHWqGN0a/jGy/Db" +
            "oMf5RSEh1zNvdwIauKgo4juW4Yk0uZO4yN+8jN3GWtSFRlZgDHTDmoJseCDMsBFgeLpCF3jojFs/xt0z/7e2FhqsDrHo" +
            "jwMGPvAVlsOsv72vTCJCkFyzy0Yum1d2lYjBpv0hGJ1vt8XzDuHYmWLwDWAysyw/IivEhmbUqBXzWizmDTFISvrWeaMe" +
            "4kAvsw7l3kjbrIYmZzt2RviGmc9gAh5D8rBQncPHun715zRiNuyG4yicIMB9yLjJi/CemItlflxgOGal2ZLsaJgvSEuJ" +
            "oD81kcqiF9utOdwVs4vxDC/fnV5zy+tuZS876MCPTVfbrnnl34ZGZfLJtOe/ZVMjxUKq6BTEFToQwuboG8OKv2QuD85n" +
            "NifuwsgW0nkny49lenM/oKZHAN2RrW91Rexs8y0+K9+Imd7L5ztuU6EpPiQm+Imw2CWXxAoJtaQnt02pm0r2lzcDiMzg" +
            "b4mZO9IjvhCjvaGob6QpN8jkZRT5zJ2xs9dnHbexJB00nfID35KqdRFTR6xJQo8Qk0wtZB8G02nAMC1v2eaXqQiyVo8b" +
            "2RIKKSMM9WXbFjoRjph1aeWm5xlXqp1VPtRGqrLaRQOF8rv6LXaZjkDtdkg6rH8xDtSXbpJWu7YY6g5qEIuPQuzFhqrB" +
            "+86dw0AOPKAK8ypavAOqShodHGyjFcqmSj4ZMpQy9FoE9V2p4bBzkKyHb/b0VU52AzKaUuwcw1yJxVnz6ObaBWkSUCcv" +
            "BCrR8H9XZKnlli+Xl0SlYiscBBM34Mi2ZobKvGQMaufoO6JS8ayexErDr8vYoWa+Ardj1oSVMMzLsVE/9a1u7xuy/tX1" +
            "S6zFdV+fnQ0zGx6oFwIi6+3b7H1fGXS5XWUfA5I2JGBnDNg2HndiF1/sAVjsuQByOZ8rbDzZVcRXy+2JoHXajgW7MObY" +
            "9JgowsldeGFkJXyesOVRmkLxHEhVI8snUDNSO7+ti9o6cuH7dj7IqQA7ijsc8vk1D7wOmY6aHygJRVhBq6K84WAPZPrX" +
            "YZ9IBdvtRq4SJOTCCii1b0oWHDn6fL8yuP2D4RmBC5bE6Ud5izxMClka5q1wy9kc6SUspE/ef7UdDUpxDYJ+ChoSt5gR" +
            "PUki3/FBG2OcZCojSR0PHepGajBTjO6OkW6A3tR6whbWDu/awSiyskdYubzdN2p3zonAyHvK+23M/YWlQib4RazgzhVI" +
            "5e1cSeVTyfCdKxCT4utdkOJkd66wvL6dKzzI3rnCg9hEz1jwlPjWkaNxZdYdJ58pMk3LZvK5Qk4b9GyhmOIRqSwQyugI" +
            "J5dNOvxrOtl8LpfWEZlkPldMsYh8JpUqZHVMPplPOjwml8llU0aetJPJpVlEJpcrpIwsBciQzfOYQtYxGcs4BSfNPVHI" +
            "m3XyBsv5YqHAeU6mgVrBYBpixAVdTibpOF7ELkiacdJOIcviwKvNZLNmXBZ84iSvay6VT2dTxnhXSDnpPM9WKKSSeccQ" +
            "UD4t8qShDsm8QQ9eM1kuh0Iun3KMSkHRySKvVNHJZbImg06+kC5I3nNO0jGiUvlcRlQ4mwVeDfGB8DK8ICeVy2XSZp5i" +
            "LpfN8IYt5Ar5os6TyoEuQAyreDKXzBTzpiyguhmHNwj4/vm82SCpbK4g8jnZdMoxOcwUYLrAS4OIdNYUBsgsX8gXRHkp" +
            "4D9nxqZThTwTLyOaA5ZzZlwxU0xxrXFA0smUEZXNQss7Ils+l8+bJEGNc05WCCWZc0yKuWI6mRM6kCwmTZ3KJdNOkZeV" +
            "LzqZvGNVIJspZkRhqSLTPUP+SaCYljLJZfIpU8wgXFGzFCilY2oOkEkLghloGksNsmmI4ixmQYuKZlQmlc+Kz1uxdjOY" +
            "z4MmFoWA86mCkzS4KCZBvnnRMIV01mjOYiGbzojL7PLZopM1alXM5LOs67FaOTAJNLU0mebsMWE6yXzG4CINyp0Xtcqa" +
            "fTIFQnIEe2AEk1lDfaGPF4VGpXNgVEw1zDLbIkRUhLa2xFDI5lIiKplJWuwV0tArRRyQBjUw4oqgF6KzJAsFUCdTMQo5" +
            "EAHXXxAytIhp03IO6w+MR8fJ5QzZZqED54QsoK2KmZSladl8WliUXAbU2BATVDklxFQoFpNmO2YKhYxgPg/6njXtWi6Z" +
            "KgpxcAtl9ZJkvlCQuaBMU1RQqWRGNGSOmyKzm+SgdKG6YBrzlhEAq5DJikpnoc9a3SEL40Q6IxCCTBZMtFE36DkQy/MV" +
            "U5l01jRISZBdRjIKY06yYHSIQi5dSKsmBSXJ8ZNN2zksat7iNDG55xD81Vh0aX7f2MTs4f1jB71pRVmM7Me8Da6mIxzq" +
            "MwenFr4lXVAYfi2K7Y6yYL5qaBWS4uFFMW7nM/Ijl2KWznOwJUI1+ueLfG1Qjfzw2pOzwHovXm90Jq/oslO8fL3R8y97" +
            "nlC9WZu4vivhHZFW68+O+U1J4YAyd8SWPDtf5b1DOcMKGRRH5E/+7nc9K/Ct1/L5+6ZABeQCZZMvorT5QlvCTtjzJVQL" +
            "n2LNUCMFAvuIA+F7QaaEmHkxXE59OXu55C3IC675ybph+N9fEPLyq4y8mfsEuKNKOxf5tpLAAWy1x1ofwRYJjU1SKiJm" +
            "HMVmUNEs9+GVN8pPo0R+JdpoEng9WF2+HJxevr1WPo9IIe+pdtoLDb6lKjBJUF9YTlgZezFv66heLA/7Pis7sDo/s7e0" +
            "MLb/6echdCYS/zBCe/kP/jk8YizeML7iNPi5DvrkddkPftn14edGqHoO+8F/vCn8JPH4uQg9+RYIfUoSIoiiIXQddBo6" +
            "HZ0BBZyFrouuByHXRzdAN0Q3QjdGN4Hfs9E56KbwezN0LjoPfm+OboFuCb+3QrdGt4Hf26IYOh9+b4cuQLeH3zugC9Ed" +
            "4TeOEmgHUNuJhtEuNIIuQknkoBRKowzKohzKowIqojuhUXQx2o0uQXdGd0FjaA8aRxNoEk1BvfahaXRXdDc0g/ajA2gW" +
            "HUR3R3NoHi2gQ2gRHUaXonugy9ARdE90FN0LldC9URktoWVUQS5aQcfQKqqi+6DLUQ2toTpqoCa6ArVQG3VQF62jDbSJ" +
            "emgLHUf3RSfQ/dD90QPQA9GD0IPRQ9BD0cPQw9Ej0CPRo9Cj0WPQY9Hj0OPRE9AT0ZPQk9FT0FPR09DT0TPQM9Gz0JXo" +
            "2eg56Lnoeej56AXohehF6MXoJeil6GXo5egV6JXoVei/0KvRVeg16LXodej16A3ojehN6M3oLeit6G3o7egd6J3oXejd" +
            "6D3oveh96P3oA+gzcwjdmbA2+iD6EPow+gj6KPoY+jj6BLoafRJa79PoM+iz6HMg28+jL6Avoi+hL0OKr6CvQsjX0NfR" +
            "N3irfhN9C30bfQd9F30Pfd9oVdU6P0A/9FpuUAsrTVAtrNr0R+jH6Cfop+hn6OfoF+iX6Ffo1+g36Lfod+j36A/oj+hP" +
            "6M/oL+iv6G/o7+gf6J/oX+jfXFkJpngI1PQ0fDo+A5+Jz8LXxdfD18c3wDcEdb0xvgk+G5+Db4pvhs/F5+Gb41vgW+Jb" +
            "4Vvj2+Db4hg+H98OX4Bvj++AL8R3xHGcwDvwTjyMd+ERzNr0ItB1B6fw/VAaZ3AW53AeF3AR3wmP4ovxbnwJvjO+Cx7D" +
            "e/A4nsCTeArvxfvwNL4rvhuewY9F+7HZ1gfwLD6I747n8DxewIfwIj6Mr0KX4nvgy/ARfE98FN8L3kv43riMl/AyrmAX" +
            "r+BjeBVX8X3w5biG13AdN3ATX4FbuI07uIvX8Qa+Em3iHt7Cx/F98Ql8P3x//AD8QPwg/GD8EPxQ/DD8cPwI/Ej8KPxo" +
            "/Bj8WPw4/Hj8BPxE/CT8ZPwU/FT8NPx0/Az8TPwsfCV+Nn4Ofi5+Hn4+fgF+IX4RfjF+CYS+FL8Mvxy/Ar8Svwr/F341" +
            "vgq/Br8Wvw6/Hr8BvxG/Cb8ZvwW/Fb8Nvx2/A78Tvwu/G78Hvxe/D78ffwB/EH8Ifxh/BH8Ufwx/HH8CX40/iT+FP40/" +
            "gz+LPwdlfB5/AX8Rfwl/GX8FfxV/DX8dfwN/E38Lfxt/B38Xfw9/H/8A/xD/CP8Y/wT/FP8MTNUv8C/xr/Cv8W/wb/Hv" +
            "8O/xH/Af8Z/wn/Ff8F/x3/DfQYL/wP/E/8L/BrOECSGUDJHrkNPI6eQMciY5i1yFrkuuR65PbkBuSG5EbkxuQs4m55Cb" +
            "QvjNyLnkPHJzcgtyS3IrcmtyG3JbEiPnk9uRC8jtyR3IheSOJE4SZAf5Bt5JhskuMkIuIknikBRJkwxQyJIcyZMCKZI7" +
            "kVFyMdlNLiF3JnchY2QPGScTZJJMkb1kH5kmdyV3IzNkPzlAZuHvQch7d/g/R+bJAjlEFslhcim5B7mMHCH3JEfJvciV" +
            "uETuTcpkiSyTCnHJCjlGVkmV3IdcTmpkjdRJgzTJFaRF2qRDumSdbJBN0iNb5Di5LzlB7kfuTx5AHkgeRB5MHkIeSh5G" +
            "Hk4eQR5JHkUeTR5DHkseRx5PnkC+jp9InkSeTJ5CnkqeRp5OnkGeSZ5FriTPJs8hzyXPI88nLyAvJC8iLyYvIS8lLyMv" +
            "J68grySvImCZCLNJryZXkdeQ15LXkdeTN5A3kjeRN5O3kI0yQq88RSv0VvI28nbyDvJO8i7ybvIe8l7yPvJ+8gHyQXIy" +
            "FupD5MPkPxbqZC3UR8gi/iho5cfIxwmzUJ8gR/HV8P5J8inyHwt1ahbq0+QzJNpCfRYs1Ocg/vPkC/9rFuqLYKG+dMoW" +
            "6stgob7y32ahvkq+Rr5OvkG+Sb5Fvk2+Q75Lvke+T35Afkh+RH5MfkJ+Sn5Gfg4y+QX5JfkV+TX5DfktvL0I/478nvyB" +
            "/JH8ifyZ/IX8lfyNXI1/Qf5O/kH+Sf5F/g3uK6aEUjpEr0NPo6fTM+iZ9Cx6XXo9en16NWb5T6c3oDekN6I3pjehZ9Nz" +
            "vJQ3pTej59Lz6M3pLegt6a3orelt6G1pjJ4P/29HL6C3p2FW9Q70QnpHGqcJeiXZQXdSYVuH6S46Qi+iSbp929q8DQKb" +
            "dHJeuENTNE0zNEtzNE8LtEjvREfpxXTo/2P/fDe9hN6ZRnnpd6HXhp8+RvfQcTpBJ+nJe+xTdC/dR6fpXany3d/xcISO" +
            "0lMbNe9GZ+h+eoDO0oP0mo6hDr07naPzdIEeonvQIj1ML6X3oJcBXdX6R+g9qdIMpTF+Tfp/fXQV+pPHapQ9SvUoey96" +
            "zcbZEl3E96ZXoTJdomycXaZHcQXeXbpC/zPOnto4e4yu0uhxtkrPJPeB+Mtpjf5vjbNrdC+p01MdZxt0iTTp/+w4ewVt" +
            "0Tbt0C5dpxt0k1u6Ht2ix+l96Ql6P3p/+gD6QPog+mD6EPpQ+jD6cPoI+kj6KPpo+hj6WPo4+nj6BPpE+iT6ZPoU+lT6" +
            "NPp0+gz6TPoseiV9Nn0OfS59Hn0+fQF9IX0RfTF9CX0pfRl9OX0FfSV9Ff0v+mp6FX0NfS19HX09fTl6A30jfRN9M30L" +
            "fSt9G307fQd9J30XfTd9D30vfR99P/0A/SD9EP0w/Qj9KP0Y/Tj9BL2afpJ+in6afoZ+ln6Ofp5+gX6Rfol+mX6FfpV+" +
            "jX6dfoN+k36Lfpv+3+tLfId+l36Pfp/+gP6Q/oj+mP6E/pT+jP6c/oL+kv6K/pr+hv6W/o7+nv6B/pH+aaDX8Wf6F+l1" +
            "/JX+jf6d/oP+0+d1/ItG+x3/BkcDD5EhOjQ0dJ2h04ZOHzpj6Myhs4Zgbj10vaHrD91g6IZDNxoaPg/BSPYfhDAKIXyo" +
            "9D5O1fPojwzeeOgmQ2cPKW/i+NkI/BTlTUSP9tuVv38cV+3w/8p4XoRZMhu97ZGbjdUTfOSehJF7GkZx/8jNvPFzhm5x" +
            "DgLp/0eaSpo3HboTZhI9NXm+Dt1s6Nyh/wOC3lsFaL4AAA==";
}
