import { ApiError, browserCsrfHeaders, expireSessionIfCurrent, request, sessionEpoch, sessionToken } from '../client';
import type { BodyOf } from '../client';
import type { components as Schemas } from '../../../../contracts/api-types';

export type ImageManifest = Schemas['schemas']['io.openbenchhub.storage.ImageSets.Manifest'];
export type ImageUpload = Schemas['schemas']['io.openbenchhub.storage.ImageUploadService.View'];
export type ImageDefinition = Schemas['schemas']['io.openbenchhub.benchmark.VisionService.Definition'];
export const imageCapabilities = () => request('get', '/api/v1/image-uploads/capabilities');
export const imageManifest = (id: string) => request('get', '/api/v1/assets/{id}/images', { path: { id } });
export const imageDefinition = (id: string) => request('get', '/api/v1/versions/{id}/images', { path: { id } });
export const createImageUpload = (body: BodyOf<'/api/v1/image-uploads', 'post'>, key: string) => request('post', '/api/v1/image-uploads', { body, headers: { 'Idempotency-Key': key } });
export const getImageUpload = (id: string, signal?: AbortSignal) => request('get', '/api/v1/image-uploads/{id}', { path: { id }, signal });
export const completeImageUpload = (id: string) => request('post', '/api/v1/image-uploads/{id}/complete', { path: { id } });
export const cancelImageUpload = (id: string) => request('delete', '/api/v1/image-uploads/{id}', { path: { id } });
export const getImageKey = (id: string) => request('get', '/api/v1/versions/{id}/image-key', { path: { id } });
export const putImageKey = (id: string, body: BodyOf<'/api/v1/versions/{id}/image-key', 'put'>) => request('put', '/api/v1/versions/{id}/image-key', { path: { id }, body });

export async function putImagePart(id: string, file: number, part: number, blob: Blob, signal: AbortSignal, direct = false): Promise<ImageUpload> {
  if(direct) {
    const signed = await request('post','/api/v1/image-uploads/{id}/files/{file}/parts/{part}/sign',{path:{id,file,part},signal});
    if(!signed?.url)throw new Error('无法取得对象存储上传地址');
    const url=new URL(signed.url);if(url.username||url.password||!['http:','https:'].includes(url.protocol)||location.protocol==='https:'&&url.protocol!=='https:')throw new Error('对象存储上传地址无效');
    const result=await fetch(url,{method:'PUT',headers:signed.headers,body:blob,signal,credentials:'omit',redirect:'error'});
    if(!result.ok)throw new ApiError(result.status,'OBJECT_UPLOAD_FAILED','对象存储上传失败，请检查网络或重试');
    const confirmed=await request('post','/api/v1/image-uploads/{id}/files/{file}/parts/{part}/confirm',{path:{id,file,part},signal});
    if(!confirmed)throw new Error('无法确认上传分片');return confirmed;
  }
  const epoch = sessionEpoch(); const token = sessionToken();
  const response = await fetch(`/api/v1/image-uploads/${id}/files/${file}/parts/${part}`, { method: 'PUT', credentials: 'include', signal, body: blob,
    headers: { ...browserCsrfHeaders('put'), 'Content-Type': 'application/octet-stream', ...(token ? { Authorization: `Bearer ${token}` } : {}) } });
  if (!response.ok) { if (response.status === 401) expireSessionIfCurrent(epoch); const err = await response.json().catch(() => ({})); throw new ApiError(response.status, err.code ?? 'UPLOAD_FAILED', err.message ?? '分片上传失败'); }
  return response.json();
}
