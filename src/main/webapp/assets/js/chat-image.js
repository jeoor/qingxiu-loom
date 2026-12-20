const MAX_IMAGE_BYTES = 12 * 1024 * 1024;
const MAX_EDGE = 800;

/** Browser-side compression and a compact visual hash for gallery matching. */
export function compressChatImage(file) {
  return new Promise(async (resolve, reject) => {
    if (!file || !/^image\/(jpeg|png|webp)$/i.test(file.type)) {
      reject(new Error('只支持 JPG、PNG 或 WebP'));
      return;
    }
    if (file.size > MAX_IMAGE_BYTES) {
      reject(new Error('图片不能超过 12 MB'));
      return;
    }
    try {
      const bitmap = await createImageBitmap(file);
      const scale = Math.min(1, MAX_EDGE / Math.max(bitmap.width, bitmap.height));
      const canvas = document.createElement('canvas');
      canvas.width = Math.max(1, Math.round(bitmap.width * scale));
      canvas.height = Math.max(1, Math.round(bitmap.height * scale));
      const context = canvas.getContext('2d', {willReadFrequently: true});
      context.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
      const blob = await new Promise(done => canvas.toBlob(done, 'image/webp', .82));
      if (!blob) throw new Error('图片压缩失败');
      const small = document.createElement('canvas');
      small.width = 9; small.height = 8;
      const hashContext = small.getContext('2d', {willReadFrequently: true});
      hashContext.fillStyle = '#F7F5EF';
      hashContext.fillRect(0, 0, 9, 8);
      hashContext.drawImage(bitmap, 0, 0, 9, 8);
      const pixels = hashContext.getImageData(0, 0, 9, 8).data;
      const lum = [];
      for (let i = 0; i < pixels.length; i += 4) {
        lum.push(pixels[i] * .299 + pixels[i + 1] * .587 + pixels[i + 2] * .114);
      }
      let bits = 0n, bit = 0;
      for (let y = 0; y < 8; y++) {
        for (let x = 0; x < 8; x++) {
          if (lum[y * 9 + x] > lum[y * 9 + x + 1]) bits |= 1n << BigInt(bit);
          bit++;
        }
      }
      // Recognition thumbnail: compressed JPEG, never the original file; sent only for in-memory matching.
      const recognitionScale = Math.min(1, 384 / Math.max(bitmap.width, bitmap.height));
      const recognition = document.createElement('canvas');
      recognition.width = Math.max(1, Math.round(bitmap.width * recognitionScale));
      recognition.height = Math.max(1, Math.round(bitmap.height * recognitionScale));
      const recognitionContext = recognition.getContext('2d');
      recognitionContext.fillStyle = '#F7F5EF';
      recognitionContext.fillRect(0, 0, recognition.width, recognition.height);
      recognitionContext.drawImage(bitmap, 0, 0, recognition.width, recognition.height);
      const thumb = recognition.toDataURL('image/jpeg', .82);
      bitmap.close();
      resolve({blob, thumb, width: canvas.width, height: canvas.height, hash: bits.toString(16).padStart(16, '0')});
    } catch (error) {
      reject(new Error(error?.message === '图片压缩失败' ? error.message : '图片无法读取，请换一张 JPG、PNG 或 WebP'));
    }
  });
}
