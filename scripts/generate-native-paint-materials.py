#!/usr/bin/env python3
"""Relink host matc 1.56.0 with selective IBL effects for Android vehicle materials."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile


REVISION = "003e5005713cba55cbd3f3a423c472000b96b868"
SDK_SHA256 = {
    "bin/resgen": "7af4c9ffb45d0f873150180be20ef4b072a06870e908a0b460962bcda03a24ff",
    "bin/glslminifier": "b918a3017d8c3cd9492bf6f6e0fb4b3bfafe481afc7e58c9e362fcd2307c3fee",
    "lib/arm64/libfilamat.a": "be1a9d6111cb03b2125963e6fe7ebedd4100f87f986bfc689f3909e57912ebce",
    "lib/arm64/libfilabridge.a": "516b359aa1d2b1d592690acd4f09e560db4896368deda3be77369cce701d3002",
    "lib/arm64/libfilaflat.a": "4bfa241baefa1426f3cfe756ab049697ae7210fbdd220b338f00e86edd1c1ffb",
    "lib/arm64/libsmol-v.a": "c3792da341a70232759617c335b185117cd8b6c699e016e61a646b723448f87a",
    "lib/arm64/libutils.a": "67f5b744b06f47d7968f786bc9eca3915c2ee4317aa66eb46cfbafe077fefbf5",
}
ROOT = Path(__file__).resolve().parents[1]
SOURCES = ROOT / "app/src/main/materials"
PACKAGES = ROOT / "app/src/main/assets/materials"


def run(*args, **options):
    return subprocess.run(args, check=True, **options)


def patched_shader(source, implementation):
    marker = "vec3 prefilteredRadiance(const vec3 r, float perceptualRoughness) {"
    replacements = {
        "    return decodeDataForIBL(textureLod(sampler0_iblSpecular, r, lod));":
            "    return decodeDataForIBL(textureLod(sampler0_iblSpecular, impulseReflectionDirection(r), lod));",
        "        vec3 r = getReflectedVector(pixel, shading_normal);":
            "        vec3 r = getSpecularDominantDirection(shading_normal, shading_reflected, pixel.perceptualRoughness);",
        "        vec3 clearCoatR = shading_reflected;":
            "        vec3 clearCoatR = getSpecularDominantDirection(shading_normal, shading_reflected, pixel.clearCoatPerceptualRoughness);",
    }
    if any(source.count(line) != 1 for line in (marker, *replacements)):
        raise SystemExit("Filament's IBL implementation changed")
    source = source.replace(marker, "#ifdef IMPULSE_PAINT_FLOW\n" + implementation + "\n#endif\n\n" + marker)
    # Three mixes both reflection rays toward the normal by perceptual roughness squared.
    for stock, paint in replacements.items():
        source = source.replace(stock, "#ifdef IMPULSE_PAINT_FLOW\n" + paint + "\n#else\n" + stock + "\n#endif")
    return source


def link_compiler(source, sdk, build):
    shaders = source / "shaders"
    order = re.search(r"set\(SHADERS\s+(.+?)\)", (shaders / "CMakeLists.txt").read_text(), re.S)[1].split()
    tools = sdk / "bin"
    shader_objects = []
    for path in order:
        shader = shaders / path
        output = build / shader.name
        if shader.name == "light_indirect.fs":
            patched = build / "patched-light_indirect.fs"
            patched.write_text(patched_shader(shader.read_text(), (SOURCES / "paint-flow.glsl").read_text()))
            shader = patched
        run(tools / "glslminifier", "-o", output, shader)
        shader_objects.append(output)
    run(tools / "resgen", "--text", "--keep", "--quiet", "-p", "shaders", "-x", build, *shader_objects)
    run("clang", "-c", "shaders.apple.S", "-o", "shaders.o", cwd=build)

    notices = build / "licenses"
    notices.mkdir()
    with (notices / "licenses.inc").open("w") as output:
        for dependency in ("getopt", "glslang", "spirv-cross", "spirv-tools", "smol-v"):
            license_path = source / "third_party" / dependency / "LICENSE"
            if license_path.is_file():
                print(json.dumps(dependency + "\n" + license_path.read_text()), ",", file=output)

    includes = (sdk / "include", source / "libs/utils/include", build, source / "libs/filabridge/include",
                source / "libs/filamat/src", source / "third_party/getopt/include",
                source / "third_party/glslang", source / "third_party/glslang/SPIRV",
                source / "third_party/smol-v/source")
    matc = source / "tools/matc/src"
    archives = sdk / "lib/arm64"
    compiler = build / "matc"
    run("clang++", "-std=c++17", "-O2", "-Wno-invalid-specialization", *("-I" + str(path) for path in includes),
        matc / "main.cpp", *sorted((matc / "matc").glob("*.cpp")), build / "shaders.o",
        *(archives / ("lib" + name + ".a") for name in ("filamat", "filabridge", "filaflat", "smol-v", "utils")),
        "-framework", "Foundation", "-o", compiler)
    return compiler


def compile_packages(compiler, build, output):
    template = (SOURCES / "paint-flow.mat.in").read_text()
    for model in ("base", "specular"):
        specular = model == "specular"
        parameters = (
            "{ type : float, name : ior },\n"
            "        { type : float, name : specularStrength },\n"
            "        { type : float3, name : specularColorFactor }"
            if specular else "{ type : float, name : reflectance }"
        )
        inputs = (
            "material.ior = materialParams.ior;\n"
            "        material.specularFactor = materialParams.specularStrength;\n"
            "        material.specularColorFactor = materialParams.specularColorFactor;"
            if specular else "material.reflectance = materialParams.reflectance;"
        )
        definition = build / (model + ".mat")
        definition.write_text(template.replace("${MODEL}", model)
            .replace("${REFLECTANCE_PARAMS}", parameters).replace("${REFLECTANCE_INPUTS}", inputs))
        package = output / ("paint-flow-" + model + ".filamat")
        with (build / (model + "-shader.txt")).open("w+") as report:
            run(compiler, "-p", "mobile", "-a", "opengl", "-l", "1", "-S", "-DIMPULSE_PAINT_FLOW=1",
                "-t", "-o", package, definition, stdout=report, stderr=subprocess.STDOUT)
            report.seek(0)
            shader = report.read()
            if not re.search(r"textureLod\(sampler0_iblSpecular,\s*impulseReflectionDirection", shader):
                raise SystemExit("The generated specular shader did not apply reflection flow")
            if not re.search(r"direction = impulseFlowDirection\(\w+\);\s*"
                             r"return vec3\(-direction\.z, direction\.y, direction\.x\);", shader):
                raise SystemExit("The generated specular shader did not rotate the equirectangular lookup")
            for direction, roughness in (("r", "perceptualRoughness"), ("clearCoatR", "clearCoatPerceptualRoughness")):
                ray = (rf"float (\w+) = pixel\.{roughness};\s*vec3 {direction} = "
                       r"getSpecularDominantDirection\(shading_normal, shading_reflected, \1\)")
                if not re.search(ray, shader):
                    raise SystemExit(f"The generated paint shader did not use {roughness} for its direction")
            if not re.search(r"textureLod\(sampler0_iblSpecular,\s*n,", shader):
                raise SystemExit("The generated diffuse shader did not preserve the stock lookup")
        print(package.name, hashlib.sha256(package.read_bytes()).hexdigest())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True, help="Filament v1.56.0 Git checkout")
    parser.add_argument("--sdk", type=Path, required=True, help="Extracted official Filament 1.56.0 macOS SDK")
    parser.add_argument("--output", type=Path, default=PACKAGES)
    args = parser.parse_args()
    source, sdk = args.source.resolve(), args.sdk.resolve()
    actual = subprocess.check_output(["git", "-C", source, "rev-parse", "HEAD"], text=True).strip()
    if actual != REVISION:
        raise SystemExit(f"Expected Filament {REVISION}, got {actual}")
    run("git", "-C", source, "diff", "--quiet", "HEAD", "--", "shaders", "tools/matc", "libs", "third_party")
    for path, expected in SDK_SHA256.items():
        if hashlib.sha256((sdk / path).read_bytes()).hexdigest() != expected:
            raise SystemExit(f"Unexpected SDK file: {path}")
    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="impulse-matc-") as directory:
        build = Path(directory)
        compiler = link_compiler(source, sdk, build)
        compile_packages(compiler, build, args.output.resolve())


if __name__ == "__main__":
    main()
