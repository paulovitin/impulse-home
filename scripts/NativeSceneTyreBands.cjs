// Keep the tread static and bake only the triangles affected by rim diameter.

function numericArray(values, length, name) {
    if ((!Array.isArray(values) && !ArrayBuffer.isView(values)) || values.length !== length) {
        throw new Error('Invalid tyre ' + name + ' length');
    }
    for (const value of values) {
        if (!Number.isFinite(value) || !Number.isFinite(Math.fround(value))) throw new Error('Invalid tyre ' + name + ' value');
    }
}

function float32(values) {
    return values instanceof Float32Array ? values : Float32Array.from(values);
}

function indexArray(values, vertexCount) {
    return vertexCount > 65535 ? Uint32Array.from(values) : Uint16Array.from(values);
}

function offsetAt(value, low, high, fraction) {
    const moved = Math.fround(value + (low * (1 - fraction) + high * fraction));
    if (!Number.isFinite(moved)) throw new Error('Nonfinite baked tyre position');
    return moved;
}

function partition(indices, vertexCount, moves) {
    const count = indices ? indices.length : vertexCount;
    if (!count || count % 3) throw new Error('Invalid tyre triangle count');
    const fixed = [], varying = [], source = [];
    const shared = new Uint8Array(vertexCount);
    // A positive slot encodes the assigned band index plus one.
    const slots = new Uint32Array(vertexCount);
    for (let i = 0; i < count; i += 3) {
        const a = indices ? indices[i] : i;
        const b = indices ? indices[i + 1] : i + 1;
        const c = indices ? indices[i + 2] : i + 2;
        for (const index of [a, b, c]) {
            if (!Number.isInteger(index) || index < 0 || index >= vertexCount) throw new Error('Invalid tyre triangle index');
        }
        if (!(moves[a] || moves[b] || moves[c])) {
            fixed.push(a, b, c);
            shared[a] = shared[b] = shared[c] = 1;
            continue;
        }
        for (const index of [a, b, c]) {
            if (!slots[index]) {
                source.push(index);
                slots[index] = source.length;
            }
            varying.push(slots[index] - 1);
        }
    }
    return {fixed: indexArray(fixed, vertexCount), varying: indexArray(varying, source.length), source, shared};
}

function updateNormals(xyz, normals, indices, source, shared) {
    const sum = new Float32Array(normals.length);
    for (let i = 0; i < indices.length; i += 3) {
        const a = indices[i] * 3, b = indices[i + 1] * 3, c = indices[i + 2] * 3;
        const abX = xyz[b] - xyz[a], abY = xyz[b + 1] - xyz[a + 1], abZ = xyz[b + 2] - xyz[a + 2];
        const acX = xyz[c] - xyz[a], acY = xyz[c + 1] - xyz[a + 1], acZ = xyz[c + 2] - xyz[a + 2];
        const x = abY * acZ - abZ * acY, y = abZ * acX - abX * acZ, z = abX * acY - abY * acX;
        for (let vertex = i; vertex < i + 3; vertex++) {
            const at = indices[vertex] * 3;
            sum[at] += x;
            sum[at + 1] += y;
            sum[at + 2] += z;
        }
    }
    for (let vertex = 0; vertex < source.length; vertex++) {
        // The still side keeps authored normals at the split, so the moving side
        // uses those same normals on shared vertices.
        if (shared[source[vertex]]) continue;
        const at = vertex * 3;
        const length = Math.hypot(sum[at], sum[at + 1], sum[at + 2]);
        if (!Number.isFinite(length)) throw new Error('Nonfinite baked tyre normal');
        if (length > 0) for (let axis = 0; axis < 3; axis++) normals[at + axis] = sum[at + axis] / length;
    }
}

/**
 * Keep fixed vertices in source order, and reuse the same compact indices for
 * the stock moving band and each of the four aftermarket diameters.
 */
function splitTyre({xyz, normals, indices}, targets, fractions) {
    const length = xyz?.length;
    if (!length || length % 3) throw new Error('Invalid tyre POSITION length');
    if (targets?.length !== 2) throw new Error('Expected two tyre endpoints');
    const [low, high] = targets;
    numericArray(xyz, length, 'POSITION');
    numericArray(normals, length, 'NORMAL');
    numericArray(low, length, 'low endpoint');
    numericArray(high, length, 'high endpoint');
    numericArray(fractions, 4, 'fractions');
    for (const fraction of fractions) {
        if (fraction < 0 || fraction > 1) throw new Error('Invalid tyre interpolation fraction');
    }
    if (indices != null && !Array.isArray(indices) && !ArrayBuffer.isView(indices)) {
        throw new Error('Invalid tyre indices');
    }
    xyz = float32(xyz);
    normals = float32(normals);
    const vertexCount = length / 3;
    const moves = new Uint8Array(vertexCount);
    for (let vertex = 0; vertex < vertexCount; vertex++) {
        const start = vertex * 3;
        for (let axis = start; axis < start + 3; axis++) {
            if (!low[axis] && !high[axis]) continue;
            for (const fraction of fractions) {
                if (offsetAt(xyz[axis], low[axis], high[axis], fraction) !== xyz[axis]) moves[vertex] = 1;
            }
        }
    }
    const split = partition(indices, vertexCount, moves);
    const fixed = {xyz, normals, indices: split.fixed};
    const base = {xyz: new Float32Array(split.source.length * 3),
        normals: new Float32Array(split.source.length * 3), indices: split.varying};
    const bands = [base];
    for (let vertex = 0; vertex < split.source.length; vertex++) {
        const at = vertex * 3, src = split.source[vertex] * 3;
        for (let axis = 0; axis < 3; axis++) {
            base.xyz[at + axis] = xyz[src + axis];
            base.normals[at + axis] = normals[src + axis];
        }
    }
    for (const fraction of fractions) {
        const positions = new Float32Array(base.xyz.length);
        const shading = base.normals.slice();
        for (let vertex = 0; vertex < split.source.length; vertex++) {
            const at = vertex * 3, src = split.source[vertex] * 3;
            for (let axis = 0; axis < 3; axis++) {
                positions[at + axis] = offsetAt(xyz[src + axis], low[src + axis], high[src + axis], fraction);
            }
        }
        updateNormals(positions, shading, split.varying, split.source, split.shared);
        bands.push({xyz: positions, normals: shading, indices: split.varying});
    }
    return {fixed, bands};
}

module.exports = {splitTyre};
