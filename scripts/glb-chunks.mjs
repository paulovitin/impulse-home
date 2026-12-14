const JSON_CHUNK = 0x4e4f534a;
export const BIN_CHUNK = 0x004e4942;
export const align4 = (value) => (value + 3) & ~3;

export function parseGlb(buffer) {
  if (buffer.readUInt32LE(0) !== 0x46546c67) throw new Error('Not a GLB file.');
  let offset = 12;
  let jsonBuffer;
  let binBuffer;
  while (offset < buffer.length) {
    const length = buffer.readUInt32LE(offset);
    const type = buffer.readUInt32LE(offset + 4);
    const data = buffer.subarray(offset + 8, offset + 8 + length);
    if (type === JSON_CHUNK) jsonBuffer = data;
    if (type === BIN_CHUNK) binBuffer = data;
    offset += 8 + length;
  }
  if (!jsonBuffer || !binBuffer) throw new Error('GLB is missing JSON or BIN data.');
  return { json: JSON.parse(jsonBuffer.toString('utf8')), binBuffer };
}

export function buildGlb(json, binBuffer) {
  const rawJson = Buffer.from(JSON.stringify(json), 'utf8');
  const jsonBuffer = Buffer.alloc(align4(rawJson.length), 0x20);
  rawJson.copy(jsonBuffer);
  const paddedBin = Buffer.alloc(align4(binBuffer.length));
  binBuffer.copy(paddedBin);
  const header = Buffer.alloc(12);
  const jsonHeader = Buffer.alloc(8);
  const binHeader = Buffer.alloc(8);
  const total = 12 + 8 + jsonBuffer.length + 8 + paddedBin.length;
  header.writeUInt32LE(0x46546c67, 0);
  header.writeUInt32LE(2, 4);
  header.writeUInt32LE(total, 8);
  jsonHeader.writeUInt32LE(jsonBuffer.length, 0);
  jsonHeader.writeUInt32LE(JSON_CHUNK, 4);
  binHeader.writeUInt32LE(paddedBin.length, 0);
  binHeader.writeUInt32LE(BIN_CHUNK, 4);
  return Buffer.concat([header, jsonHeader, jsonBuffer, binHeader, paddedBin]);
}
