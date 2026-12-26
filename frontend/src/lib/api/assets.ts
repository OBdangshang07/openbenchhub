/** 资产：multipart 上传（purpose=RESOURCE/SUBMISSION）、我的资产、下载。 */
import { download, request } from '../client';
import type { QueryOf } from '../client';

/** 至多 50 MiB；ZIP 至多 256 项、展开至多 50 MiB；单账户 200 份。413 即超限。 */
export const uploadAsset = (file: File, purpose: 'RESOURCE' | 'SUBMISSION') => {
  const formData = new FormData();
  formData.set('purpose', purpose);
  formData.set('file', file);
  return request('post', '/api/v1/assets', { formData });
};

export const listMyAssets = (query?: QueryOf<'/api/v1/assets/mine', 'get'>) =>
  request('get', '/api/v1/assets/mine', { query });

export const downloadAsset = (id: string) =>
  download('/api/v1/assets/{id}/download', { id });
