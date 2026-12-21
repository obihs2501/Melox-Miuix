/*
 * Melox LX Music custom source runtime.
 *
 * Runs inside an offscreen WebView. Each imported LX Music source script is
 * evaluated in its own function scope with a dedicated `lx` object; all network
 * access goes through the native MeloxLx bridge so no browser CORS applies.
 */
(function () {
  'use strict';

  var bridge = (typeof MeloxLx !== 'undefined' && MeloxLx) ? MeloxLx : null;
  var root = (typeof globalThis !== 'undefined') ? globalThis : window;
  var realConsole = (typeof console !== 'undefined') ? console : { log: function () {} };
  var realSetTimeout = (root.setTimeout || setTimeout).bind(root);
  var realClearTimeout = (root.clearTimeout || clearTimeout).bind(root);
  var realSetInterval = (root.setInterval || setInterval).bind(root);
  var realClearInterval = (root.clearInterval || clearInterval).bind(root);

  // ---------------------------------------------------------------- bytes ----

  function utf8Encode(str) {
    str = String(str);
    if (typeof TextEncoder !== 'undefined') {
      try { return new TextEncoder().encode(str); } catch (_) {}
    }
    var out = [];
    for (var i = 0; i < str.length; i++) {
      var c = str.charCodeAt(i);
      if (c < 0x80) {
        out.push(c);
      } else if (c < 0x800) {
        out.push(0xC0 | (c >> 6), 0x80 | (c & 0x3F));
      } else if (c >= 0xD800 && c <= 0xDBFF && i + 1 < str.length) {
        var c2 = str.charCodeAt(i + 1);
        if (c2 >= 0xDC00 && c2 <= 0xDFFF) {
          i++;
          var cp = 0x10000 + ((c - 0xD800) << 10) + (c2 - 0xDC00);
          out.push(0xF0 | (cp >> 18), 0x80 | ((cp >> 12) & 0x3F), 0x80 | ((cp >> 6) & 0x3F), 0x80 | (cp & 0x3F));
        } else {
          out.push(0xEF, 0xBF, 0xBD);
        }
      } else if (c >= 0xD800 && c <= 0xDFFF) {
        out.push(0xEF, 0xBF, 0xBD);
      } else {
        out.push(0xE0 | (c >> 12), 0x80 | ((c >> 6) & 0x3F), 0x80 | (c & 0x3F));
      }
    }
    return new Uint8Array(out);
  }

  function utf8Decode(bytes) {
    if (typeof TextDecoder !== 'undefined') {
      try { return new TextDecoder('utf-8').decode(bytes); } catch (_) {}
    }
    var out = '';
    var i = 0;
    var len = bytes.length;
    while (i < len) {
      var b = bytes[i++];
      if (b < 0x80) {
        out += String.fromCharCode(b);
      } else if (b >= 0xC0 && b < 0xE0 && i < len) {
        out += String.fromCharCode(((b & 0x1F) << 6) | (bytes[i++] & 0x3F));
      } else if (b >= 0xE0 && b < 0xF0 && i + 1 < len) {
        var b2 = bytes[i++];
        var b3 = bytes[i++];
        out += String.fromCharCode(((b & 0x0F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F));
      } else if (b >= 0xF0 && i + 2 < len) {
        var c2 = bytes[i++];
        var c3 = bytes[i++];
        var c4 = bytes[i++];
        var cp = (((b & 0x07) << 18) | ((c2 & 0x3F) << 12) | ((c3 & 0x3F) << 6) | (c4 & 0x3F)) - 0x10000;
        out += String.fromCharCode(0xD800 + (cp >> 10), 0xDC00 + (cp & 0x3FF));
      } else {
        out += '�';
      }
    }
    return out;
  }

  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  var B64_LOOKUP = (function () {
    var table = new Int16Array(128);
    for (var i = 0; i < table.length; i++) table[i] = -1;
    for (var j = 0; j < B64.length; j++) table[B64.charCodeAt(j)] = j;
    return table;
  })();

  function base64Encode(bytes) {
    var out = '';
    var i = 0;
    var len = bytes.length;
    while (i < len) {
      var a = bytes[i++];
      var hasB = i < len;
      var b = hasB ? bytes[i++] : 0;
      var hasC = i < len;
      var c = hasC ? bytes[i++] : 0;
      var triple = (a << 16) | (b << 8) | c;
      out += B64[(triple >> 18) & 63] + B64[(triple >> 12) & 63] +
        (hasB ? B64[(triple >> 6) & 63] : '=') + (hasC ? B64[triple & 63] : '=');
    }
    return out;
  }

  function base64Decode(str) {
    str = String(str || '').replace(/[^A-Za-z0-9+/=]/g, '');
    var out = [];
    var buffer = 0;
    var bits = 0;
    for (var i = 0; i < str.length; i++) {
      var ch = str.charCodeAt(i);
      if (ch === 61) break; // '='
      var v = ch < 128 ? B64_LOOKUP[ch] : -1;
      if (v < 0) continue;
      buffer = (buffer << 6) | v;
      bits += 6;
      if (bits >= 8) {
        bits -= 8;
        out.push((buffer >> bits) & 0xFF);
      }
    }
    return new Uint8Array(out);
  }

  function hexEncode(bytes) {
    var out = '';
    for (var i = 0; i < bytes.length; i++) {
      var b = bytes[i];
      out += (b < 16 ? '0' : '') + b.toString(16);
    }
    return out;
  }

  function hexDecode(str) {
    str = String(str || '').replace(/[^0-9a-fA-F]/g, '');
    var len = str.length >> 1;
    var out = new Uint8Array(len);
    for (var i = 0; i < len; i++) out[i] = parseInt(str.substr(i * 2, 2), 16);
    return out;
  }

  function toBytes(data, encoding) {
    if (data === null || data === undefined) return new Uint8Array(0);
    if (data instanceof Uint8Array) return data;
    if (data instanceof ArrayBuffer) return new Uint8Array(data);
    if (ArrayBuffer.isView(data)) return new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
    if (Array.isArray(data)) return new Uint8Array(data);
    var str = String(data);
    var enc = String(encoding || 'utf-8').toLowerCase();
    if (enc === 'base64') return base64Decode(str);
    if (enc === 'hex') return hexDecode(str);
    if (enc === 'latin1' || enc === 'binary' || enc === 'ascii') {
      var out = new Uint8Array(str.length);
      for (var i = 0; i < str.length; i++) out[i] = str.charCodeAt(i) & 0xFF;
      return out;
    }
    return utf8Encode(str);
  }

  function bytesToString(bytes, encoding) {
    var enc = String(encoding || 'utf-8').toLowerCase();
    if (enc === 'hex') return hexEncode(bytes);
    if (enc === 'base64') return base64Encode(bytes);
    if (enc === 'latin1' || enc === 'binary' || enc === 'ascii') {
      var s = '';
      for (var i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
      return s;
    }
    return utf8Decode(bytes);
  }

  // --------------------------------------------------------------- Buffer ----

  class Buffer extends Uint8Array {
    toString(encoding, start, end) {
      var view = this;
      if (start !== undefined || end !== undefined) {
        view = this.subarray(start || 0, end === undefined ? this.length : end);
      }
      return bytesToString(view, encoding || 'utf-8');
    }

    equals(other) {
      if (!(other instanceof Uint8Array) || other.length !== this.length) return false;
      for (var i = 0; i < this.length; i++) {
        if (this[i] !== other[i]) return false;
      }
      return true;
    }

    copy(target, targetStart, sourceStart, sourceEnd) {
      targetStart = targetStart || 0;
      sourceStart = sourceStart || 0;
      sourceEnd = sourceEnd === undefined ? this.length : sourceEnd;
      var chunk = this.subarray(sourceStart, sourceEnd);
      var room = Math.max(0, Math.min(target.length - targetStart, chunk.length));
      for (var i = 0; i < room; i++) target[targetStart + i] = chunk[i];
      return room;
    }

    write(str, offset, length, encoding) {
      offset = offset || 0;
      if (typeof length === 'string') {
        encoding = length;
        length = undefined;
      }
      var bytes = toBytes(str, encoding);
      var count = length === undefined ? Math.min(bytes.length, this.length - offset) : Math.min(length, bytes.length, this.length - offset);
      for (var i = 0; i < count; i++) this[offset + i] = bytes[i];
      return count;
    }
  }
  Buffer.from = function (data, encoding) {
    var bytes = toBytes(data, encoding);
    return new Buffer(bytes);
  };
  Buffer.alloc = function (size, fill) {
    var buf = new Buffer(size);
    if (fill !== undefined) buf.fill(fill);
    return buf;
  };
  Buffer.allocUnsafe = Buffer.alloc;
  Buffer.concat = function (list, totalLength) {
    if (totalLength === undefined) {
      totalLength = 0;
      for (var i = 0; i < list.length; i++) totalLength += list[i].length;
    }
    var out = new Buffer(totalLength);
    var offset = 0;
    for (var j = 0; j < list.length && offset < totalLength; j++) {
      var chunk = list[j];
      var take = Math.min(chunk.length, totalLength - offset);
      for (var k = 0; k < take; k++) out[offset + k] = chunk[k];
      offset += take;
    }
    return out;
  };
  Buffer.isBuffer = function (obj) {
    return obj instanceof Uint8Array && obj.constructor && obj.constructor.name === 'Buffer';
  };
  root.Buffer = Buffer;

  function makeBuffer(bytes) {
    if (bytes instanceof Buffer) return bytes;
    return new Buffer(bytes);
  }

  // ------------------------------------------------------------------ md5 ----

  var md5 = (function () {
    var K = new Int32Array(64);
    for (var i = 0; i < 64; i++) K[i] = Math.floor(Math.abs(Math.sin(i + 1)) * 4294967296) | 0;
    var S = [
      7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
      5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
      4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
      6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    ];

    function digest(bytes) {
      var len = bytes.length;
      var total = (((len + 8) >>> 6) + 1) << 6;
      var msg = new Uint8Array(total);
      msg.set(bytes);
      msg[len] = 0x80;
      var bitLo = (len << 3) >>> 0;
      var bitHi = Math.floor(len / 536870912) >>> 0;
      msg[total - 8] = bitLo & 0xFF;
      msg[total - 7] = (bitLo >>> 8) & 0xFF;
      msg[total - 6] = (bitLo >>> 16) & 0xFF;
      msg[total - 5] = (bitLo >>> 24) & 0xFF;
      msg[total - 4] = bitHi & 0xFF;
      msg[total - 3] = (bitHi >>> 8) & 0xFF;
      msg[total - 2] = (bitHi >>> 16) & 0xFF;
      msg[total - 1] = (bitHi >>> 24) & 0xFF;
      var a0 = 0x67452301 | 0;
      var b0 = 0xEFCDAB89 | 0;
      var c0 = 0x98BADCFE | 0;
      var d0 = 0x10325476 | 0;
      var M = new Int32Array(16);
      for (var off = 0; off < total; off += 64) {
        for (var j = 0; j < 16; j++) {
          M[j] = msg[off + j * 4] | (msg[off + j * 4 + 1] << 8) |
            (msg[off + j * 4 + 2] << 16) | (msg[off + j * 4 + 3] << 24);
        }
        var A = a0;
        var B = b0;
        var C = c0;
        var D = d0;
        for (var i = 0; i < 64; i++) {
          var F;
          var g;
          if (i < 16) {
            F = (B & C) | (~B & D);
            g = i;
          } else if (i < 32) {
            F = (D & B) | (~D & C);
            g = (5 * i + 1) & 15;
          } else if (i < 48) {
            F = B ^ C ^ D;
            g = (3 * i + 5) & 15;
          } else {
            F = C ^ (B | ~D);
            g = (7 * i) & 15;
          }
          var tmp = D;
          D = C;
          C = B;
          var x = (A + F + K[i] + M[g]) | 0;
          var s = S[i];
          B = (B + ((x << s) | (x >>> (32 - s)))) | 0;
          A = tmp;
        }
        a0 = (a0 + A) | 0;
        b0 = (b0 + B) | 0;
        c0 = (c0 + C) | 0;
        d0 = (d0 + D) | 0;
      }
      var words = [a0, b0, c0, d0];
      var hex = '';
      for (var w = 0; w < 4; w++) {
        var v = words[w];
        for (var b = 0; b < 4; b++) {
          var byte = (v >>> (b * 8)) & 0xFF;
          hex += (byte < 16 ? '0' : '') + byte.toString(16);
        }
      }
      return hex;
    }

    return function (data) {
      return digest(toBytes(data));
    };
  })();

  // ------------------------------------------------------------------ AES ----

  var aes = (function () {
    var SBOX = new Uint8Array(256);
    var RCON = [0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36];

    function gfMul(a, b) {
      var p = 0;
      for (var i = 0; i < 8; i++) {
        if (b & 1) p ^= a;
        var hi = a & 0x80;
        a = (a << 1) & 0xFF;
        if (hi) a ^= 0x1B;
        b >>= 1;
      }
      return p;
    }

    function rotl8(x, s) {
      return ((x << s) | (x >> (8 - s))) & 0xFF;
    }

    (function init() {
      for (var x = 0; x < 256; x++) {
        var inv = 0;
        if (x !== 0) {
          var r = 1;
          var base = x;
          var e = 254;
          while (e > 0) {
            if (e & 1) r = gfMul(r, base);
            base = gfMul(base, base);
            e >>= 1;
          }
          inv = r;
        }
        SBOX[x] = (inv ^ rotl8(inv, 1) ^ rotl8(inv, 2) ^ rotl8(inv, 3) ^ rotl8(inv, 4) ^ 0x63) & 0xFF;
      }
    })();

    function xtime(a) {
      return ((a << 1) ^ ((a & 0x80) ? 0x1B : 0)) & 0xFF;
    }

    function expandKey(keyBytes) {
      var nk = keyBytes.length >> 2;
      var nr = nk + 6;
      var words = new Uint8Array(16 * (nr + 1));
      words.set(keyBytes);
      var temp = new Uint8Array(4);
      for (var i = nk; i < 4 * (nr + 1); i++) {
        temp[0] = words[(i - 1) * 4];
        temp[1] = words[(i - 1) * 4 + 1];
        temp[2] = words[(i - 1) * 4 + 2];
        temp[3] = words[(i - 1) * 4 + 3];
        if (i % nk === 0) {
          var t = temp[0];
          temp[0] = SBOX[temp[1]] ^ RCON[i / nk - 1];
          temp[1] = SBOX[temp[2]];
          temp[2] = SBOX[temp[3]];
          temp[3] = SBOX[t];
        } else if (nk > 6 && i % nk === 4) {
          temp[0] = SBOX[temp[0]];
          temp[1] = SBOX[temp[1]];
          temp[2] = SBOX[temp[2]];
          temp[3] = SBOX[temp[3]];
        }
        for (var j = 0; j < 4; j++) words[i * 4 + j] = words[(i - nk) * 4 + j] ^ temp[j];
      }
      return { words: words, nr: nr };
    }

    function addRoundKey(s, key, round) {
      for (var i = 0; i < 16; i++) s[i] ^= key.words[round * 16 + i];
    }

    function subBytes(s) {
      for (var i = 0; i < 16; i++) s[i] = SBOX[s[i]];
    }

    function shiftRows(s) {
      var t = s[1]; s[1] = s[5]; s[5] = s[9]; s[9] = s[13]; s[13] = t;
      t = s[2]; s[2] = s[10]; s[10] = t;
      t = s[6]; s[6] = s[14]; s[14] = t;
      t = s[15]; s[15] = s[11]; s[11] = s[7]; s[7] = s[3]; s[3] = t;
    }

    function mixColumns(s) {
      for (var c = 0; c < 4; c++) {
        var i = c * 4;
        var a0 = s[i];
        var a1 = s[i + 1];
        var a2 = s[i + 2];
        var a3 = s[i + 3];
        var t = a0 ^ a1 ^ a2 ^ a3;
        s[i] = a0 ^ t ^ xtime(a0 ^ a1);
        s[i + 1] = a1 ^ t ^ xtime(a1 ^ a2);
        s[i + 2] = a2 ^ t ^ xtime(a2 ^ a3);
        s[i + 3] = a3 ^ t ^ xtime(a3 ^ a0);
      }
    }

    function encryptBlock(input, out, key) {
      var s = new Uint8Array(16);
      s.set(input);
      addRoundKey(s, key, 0);
      for (var round = 1; round < key.nr; round++) {
        subBytes(s);
        shiftRows(s);
        mixColumns(s);
        addRoundKey(s, key, round);
      }
      subBytes(s);
      shiftRows(s);
      addRoundKey(s, key, key.nr);
      out.set(s);
    }

    function keyBytesOf(value) {
      if (value instanceof Uint8Array) return value;
      if (value instanceof ArrayBuffer) return new Uint8Array(value);
      if (ArrayBuffer.isView(value)) return new Uint8Array(value.buffer, value.byteOffset, value.byteLength);
      return utf8Encode(String(value === undefined || value === null ? '' : value));
    }

    return function (data, mode, key, iv) {
      var keyBytes = keyBytesOf(key);
      if (keyBytes.length !== 16 && keyBytes.length !== 24 && keyBytes.length !== 32) {
        throw new Error('Invalid AES key length: ' + keyBytes.length);
      }
      var dataBytes = toBytes(data);
      var padLen = 16 - (dataBytes.length % 16);
      var padded = new Uint8Array(dataBytes.length + padLen);
      padded.set(dataBytes);
      padded.fill(padLen, dataBytes.length);
      var expanded = expandKey(keyBytes);
      var modeName = String(mode || 'ecb').toLowerCase();
      if (modeName.indexOf('-') >= 0) modeName = modeName.split('-').pop();
      if (modeName !== 'ecb' && modeName !== 'cbc') throw new Error('Unsupported AES mode: ' + mode);
      var out = new Uint8Array(padded.length);
      var prev = new Uint8Array(16);
      if (modeName === 'cbc') {
        var ivBytes = keyBytesOf(iv === undefined || iv === null ? '' : iv);
        for (var k = 0; k < 16; k++) prev[k] = k < ivBytes.length ? ivBytes[k] : 0;
      }
      var block = new Uint8Array(16);
      var encrypted = new Uint8Array(16);
      for (var off = 0; off < padded.length; off += 16) {
        if (modeName === 'cbc') {
          for (var j = 0; j < 16; j++) block[j] = padded[off + j] ^ prev[j];
        } else {
          for (var b = 0; b < 16; b++) block[b] = padded[off + b];
        }
        encryptBlock(block, encrypted, expanded);
        for (var m = 0; m < 16; m++) out[off + m] = encrypted[m];
        if (modeName === 'cbc') prev.set(encrypted);
      }
      return new Buffer(out);
    };
  })();

  // ----------------------------------------------------------- random bytes ---

  function randomBytes(size) {
    size = Math.max(0, size | 0);
    if (bridge && typeof bridge.randomBytesHex === 'function') {
      try {
        var hex = bridge.randomBytesHex(size);
        if (typeof hex === 'string' && hex.length >= size * 2) {
          return Buffer.from(hex.substr(0, size * 2), 'hex');
        }
      } catch (_) {}
    }
    var out = new Uint8Array(size);
    for (var i = 0; i < size; i++) out[i] = Math.floor(Math.random() * 256);
    return new Buffer(out);
  }

  // ------------------------------------------------------------------ RSA ----

  function parseRsaPublicKey(key) {
    var text = (key instanceof Uint8Array) ? utf8Decode(key) : String(key === undefined || key === null ? '' : key);
    var match = /-----BEGIN ([A-Z0-9 ]+)-----([\s\S]*?)-----END \1-----/.exec(text);
    var b64;
    if (match) {
      b64 = match[2].replace(/\s+/g, '');
    } else {
      b64 = text.replace(/\s+/g, '');
    }
    var der = base64Decode(b64);

    function readTlv(bytes, offset) {
      var tag = bytes[offset++];
      var len = bytes[offset++];
      if (len & 0x80) {
        var n = len & 0x7F;
        len = 0;
        for (var i = 0; i < n; i++) len = (len << 8) | bytes[offset++];
      }
      return { tag: tag, content: bytes.subarray(offset, offset + len), next: offset + len };
    }

    function toBigInt(bytes) {
      if (!bytes || bytes.length === 0) return BigInt(0);
      var hex = '';
      for (var i = 0; i < bytes.length; i++) hex += (bytes[i] < 16 ? '0' : '') + bytes[i].toString(16);
      return BigInt('0x' + hex);
    }

    var seq = readTlv(der, 0);
    var first = readTlv(seq.content, 0);
    if (first.tag === 0x30) {
      // SubjectPublicKeyInfo: SEQUENCE { AlgorithmIdentifier, BIT STRING }
      var second = readTlv(seq.content, first.next);
      if (second.tag !== 0x03) throw new Error('Invalid RSA public key');
      var inner = second.content.subarray(1);
      var rsaSeq = readTlv(inner, 0);
      var nTlv = readTlv(rsaSeq.content, 0);
      var eTlv = readTlv(rsaSeq.content, nTlv.next);
      return { n: toBigInt(nTlv.content), e: toBigInt(eTlv.content) };
    }
    if (first.tag === 0x02) {
      // PKCS#1: SEQUENCE { INTEGER n, INTEGER e }
      var eTlv2 = readTlv(seq.content, first.next);
      return { n: toBigInt(first.content), e: toBigInt(eTlv2.content) };
    }
    throw new Error('Unsupported RSA public key format');
  }

  function bigIntToBytes(value, length) {
    var hex = value.toString(16);
    if (hex.length > length * 2) throw new Error('RSA block overflow');
    while (hex.length < length * 2) hex = '0' + hex;
    var out = new Uint8Array(length);
    for (var i = 0; i < length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
    return out;
  }

  function modPow(base, exp, mod) {
    var result = BigInt(1);
    base %= mod;
    while (exp > BigInt(0)) {
      if (exp & BigInt(1)) result = (result * base) % mod;
      base = (base * base) % mod;
      exp >>= BigInt(1);
    }
    return result;
  }

  function rsaEncrypt(data, key) {
    var pub = parseRsaPublicKey(key);
    var k = Math.ceil(pub.n.toString(2).length / 8);
    var maxChunk = k - 11;
    if (maxChunk <= 0) throw new Error('RSA key too small');
    var dataBytes = toBytes(data);
    var out = [];
    var offset = 0;
    do {
      var chunk = dataBytes.subarray(offset, Math.min(offset + maxChunk, dataBytes.length));
      var psLen = k - chunk.length - 3;
      var block = new Uint8Array(k);
      block[0] = 0x00;
      block[1] = 0x02;
      var pad = randomBytes(psLen);
      for (var i = 0; i < psLen; i++) {
        var b = pad[i];
        block[2 + i] = b === 0 ? 1 : b;
      }
      block[2 + psLen] = 0x00;
      for (var j = 0; j < chunk.length; j++) block[3 + psLen + j] = chunk[j];
      var m = BigInt(0);
      for (var x = 0; x < k; x++) m = (m << BigInt(8)) | BigInt(block[x]);
      var c = modPow(m, pub.e, pub.n);
      var encrypted = bigIntToBytes(c, k);
      for (var y = 0; y < encrypted.length; y++) out.push(encrypted[y]);
      offset += chunk.length;
    } while (offset < dataBytes.length);
    return new Buffer(new Uint8Array(out));
  }

  // ---------------------------------------------------------------- utils ----

  var utils = {
    buffer: {
      from: function (data, encoding) {
        return Buffer.from(data, encoding);
      },
      bufToString: function (buf, encoding) {
        return bytesToString(toBytes(buf), encoding || 'utf-8');
      },
    },
    crypto: {
      md5: function (data) {
        return md5(toBytes(data));
      },
      aesEncrypt: function (data, mode, key, iv) {
        return aes(data, mode, key, iv);
      },
      rsaEncrypt: function (data, key) {
        return rsaEncrypt(data, key);
      },
      randomBytes: function (size) {
        return randomBytes(size);
      },
    },
  };

  // ------------------------------------------------------- HTTP via bridge ----

  var nextHttpId = 1;
  var pendingHttp = Object.create(null);

  function lxRequest(url, options, callback) {
    if (typeof options === 'function') {
      callback = options;
      options = {};
    }
    options = options || {};
    var reqId = nextHttpId++;
    pendingHttp[reqId] = typeof callback === 'function' ? callback : null;
    var headers = {};
    if (options.headers && typeof options.headers === 'object') {
      Object.keys(options.headers).forEach(function (name) {
        var value = options.headers[name];
        if (value !== undefined && value !== null) headers[String(name)] = String(value);
      });
    }
    var payload = {
      method: String(options.method || 'GET').toUpperCase(),
      headers: headers,
      timeout: typeof options.timeout === 'number' ? options.timeout : 0,
    };
    var followMax = options.follow_max !== undefined ? options.follow_max : options.followMax;
    if (typeof followMax === 'number') payload.followMax = followMax;
    if (options.form && typeof options.form === 'object') {
      payload.form = options.form;
    } else if (options.body !== undefined && options.body !== null) {
      var body = options.body;
      if (typeof body === 'string') {
        payload.body = body;
      } else if (body instanceof ArrayBuffer || ArrayBuffer.isView(body) || Array.isArray(body)) {
        payload.bodyBase64 = base64Encode(toBytes(body));
      } else {
        payload.body = JSON.stringify(body);
      }
    }
    if (!bridge || typeof bridge.httpRequest !== 'function') {
      delete pendingHttp[reqId];
      if (typeof callback === 'function') {
        realSetTimeout(function () { callback(new Error('HTTP bridge unavailable')); }, 0);
      }
      return;
    }
    try {
      bridge.httpRequest(reqId, String(url), JSON.stringify(payload));
    } catch (e) {
      delete pendingHttp[reqId];
      if (typeof callback === 'function') {
        realSetTimeout(function () { callback(e); }, 0);
      }
    }
  }

  root.__lxHttpCallback = function (reqId, status, statusMessage, headersJson, bodyBase64, finalUrl, error) {
    var cb = pendingHttp[reqId];
    delete pendingHttp[reqId];
    if (typeof cb !== 'function') return;
    if (error) {
      try { cb(new Error(String(error))); } catch (e) { realConsole.error(e); }
      return;
    }
    var bytes;
    try {
      bytes = base64Decode(bodyBase64 || '');
    } catch (_) {
      bytes = new Uint8Array(0);
    }
    var body = new Buffer(bytes);
    var headers = {};
    try { headers = JSON.parse(headersJson || '{}'); } catch (_) {}
    var resp = {
      statusCode: status,
      statusMessage: statusMessage || '',
      headers: headers,
      body: body,
      url: finalUrl || '',
    };
    try {
      cb(null, resp, body);
    } catch (e) {
      realConsole.error(e);
    }
  };

  // ------------------------------------------------------------- fetch shim ---

  function makeResponse(status, statusMessage, headers, bytes, url) {
    return {
      ok: status >= 200 && status < 300,
      status: status,
      statusText: statusMessage || '',
      url: url || '',
      headers: {
        get: function (name) {
          var key = String(name).toLowerCase();
          return Object.prototype.hasOwnProperty.call(headers, key) ? headers[key] : null;
        },
      },
      text: function () { return Promise.resolve(utf8Decode(bytes)); },
      json: function () {
        return Promise.resolve().then(function () { return JSON.parse(utf8Decode(bytes)); });
      },
      arrayBuffer: function () {
        var copy = new Uint8Array(bytes.length);
        copy.set(bytes);
        return Promise.resolve(copy.buffer);
      },
    };
  }

  root.fetch = function (url, options) {
    options = options || {};
    return new Promise(function (resolve, reject) {
      lxRequest(url, options, function (err, resp, body) {
        if (err) {
          reject(err);
          return;
        }
        var bytes = toBytes(body || (resp && resp.body) || new Uint8Array(0));
        resolve(makeResponse(resp.statusCode, resp.statusMessage, resp.headers || {}, bytes, resp.url));
      });
    });
  };

  // ------------------------------------------------------------ script host ---

  var runtimes = Object.create(null);

  function makeScriptConsole(scriptId) {
    function emit(level) {
      return function () {
        try {
          var parts = [];
          for (var i = 0; i < arguments.length; i++) {
            var arg = arguments[i];
            if (typeof arg === 'string') {
              parts.push(arg);
            } else {
              try { parts.push(JSON.stringify(arg)); } catch (_) { parts.push(String(arg)); }
            }
          }
          var line = parts.join(' ');
          if (line.length > 800) line = line.slice(0, 800) + '…';
          if (bridge && typeof bridge.log === 'function') bridge.log(scriptId, level, line);
        } catch (_) {}
      };
    }
    return {
      log: emit('log'),
      info: emit('info'),
      warn: emit('warn'),
      error: emit('error'),
      debug: emit('debug'),
    };
  }

  root.__lxLoadScript = function (scriptId, name, code) {
    try {
    var rt = { handler: null, console: makeScriptConsole(scriptId) };
    runtimes[scriptId] = rt;
    code = String(code || '');
    var lx = {
      EVENT_NAMES: { request: 'request', inited: 'inited', updateAlert: 'updateAlert' },
      version: '2.11.0',
      env: 'desktop',
      currentScriptInfo: {
        name: String(name || ''),
        description: '',
        version: '',
        author: '',
        homepage: '',
        rawScript: code,
      },
      utils: utils,
      request: lxRequest,
      on: function (eventName, handler) {
        if (eventName === 'request' && typeof handler === 'function') rt.handler = handler;
      },
      send: function (eventName, data) {
        if (eventName === 'inited') {
          try {
            if (bridge && typeof bridge.onInited === 'function') {
              bridge.onInited(scriptId, JSON.stringify(data || {}));
            }
          } catch (_) {}
        } else if (eventName === 'updateAlert') {
          try {
            if (bridge && typeof bridge.log === 'function') bridge.log(scriptId, 'info', 'updateAlert ignored');
          } catch (_) {}
        }
      },
    };
    // Never use the real Window object as a prototype: properties such as
    // `window` are getter-only there, so assigning to them throws in strict
    // mode. Forward reads to the real global and keep writes local instead.
    var sandboxTarget = {};
    var sandbox = new Proxy(sandboxTarget, {
      get: function (target, prop) {
        if (prop in target) return target[prop];
        if (prop in root) return root[prop];
        return undefined;
      },
      set: function (target, prop, value) {
        target[prop] = value;
        return true;
      },
      has: function (target, prop) {
        return (prop in target) || (prop in root);
      },
      deleteProperty: function (target, prop) {
        delete target[prop];
        return true;
      },
    });
    sandbox.lx = lx;
    sandbox.window = sandbox;
    sandbox.self = sandbox;
    sandbox.global = sandbox;
    sandbox.globalThis = sandbox;
    var moduleObj = { exports: {} };
    var fakeRequire = function (id) {
      throw new Error('require is not available: ' + id);
    };
    try {
      var factory = new Function(
        'globalThis', 'window', 'self', 'global', 'lx',
        'setTimeout', 'clearTimeout', 'setInterval', 'clearInterval',
        'console', 'document', 'navigator', 'location', 'process', 'module', 'exports', 'require',
        code + '\n//# sourceURL=melox-lx-' + scriptId + '.js'
      );
      factory.call(
        sandbox, sandbox, sandbox, sandbox, sandbox, lx,
        realSetTimeout, realClearTimeout, realSetInterval, realClearInterval,
        rt.console,
        (typeof document !== 'undefined' ? document : undefined),
        (typeof navigator !== 'undefined' ? navigator : undefined),
        (typeof location !== 'undefined' ? location : undefined),
        undefined, moduleObj, moduleObj.exports, fakeRequire
      );
    } catch (err) {
      try {
        if (bridge && typeof bridge.onLoadError === 'function') {
          bridge.onLoadError(scriptId, String(err && err.stack ? err.stack : err));
        }
      } catch (_) {}
    }
    } catch (err) {
      try {
        if (bridge && typeof bridge.onLoadError === 'function') {
          bridge.onLoadError(scriptId, String(err && err.stack ? err.stack : err));
        }
      } catch (_) {}
    }
  };

  root.__lxRequestUrl = function (scriptId, reqId, payloadJson) {
    var rt = runtimes[scriptId];
    if (!rt || typeof rt.handler !== 'function') {
      try { if (bridge && bridge.onUrlResult) bridge.onUrlResult(reqId, false, 'request handler not registered'); } catch (_) {}
      return;
    }
    var payload;
    try {
      payload = JSON.parse(payloadJson);
    } catch (e) {
      try { if (bridge && bridge.onUrlResult) bridge.onUrlResult(reqId, false, 'invalid payload'); } catch (_) {}
      return;
    }
    var finish = function (ok, value) {
      try {
        if (bridge && bridge.onUrlResult) bridge.onUrlResult(reqId, ok, String(value === undefined || value === null ? '' : value));
      } catch (_) {}
    };
    var extract = function (result) {
      if (typeof result === 'string') return result;
      if (result && typeof result === 'object') {
        if (typeof result.url === 'string') return result.url;
        if (result.data && typeof result.data.url === 'string') return result.data.url;
        if (typeof result.backupUrl === 'string') return result.backupUrl;
      }
      return '';
    };
    Promise.resolve().then(function () {
      return rt.handler(payload);
    }).then(function (result) {
      var url = String(extract(result) || '').trim();
      if (url) finish(true, url);
      else finish(false, 'empty url');
    }, function (err) {
      finish(false, (err && err.message) ? err.message : String(err));
    });
  };

  if (bridge && typeof bridge.onReady === 'function') {
    try { bridge.onReady(); } catch (_) {}
  }
})();
