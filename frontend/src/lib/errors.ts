/**
 * 已知业务错误的清晰中文操作建议。
 * 后端错误码以 src/main/java 的 ApiException/ApiErrors 为准；
 * 未识别的错误保留服务端原文与 code，不泛化成「网络错误」。
 * requestId 一律由调用方另行展示，供排查。
 */
import { ApiError } from './client';

const CODE_ADVICE: Record<string, string> = {
  INVALID_CREDENTIALS: '账号或密码不正确，请核对后重试。',
  NOT_FOUND: '内容不存在或已下架，请返回列表确认地址。',
  FORBIDDEN: '当前账号没有执行此操作的权限。',
  CONFLICT: '内容与服务端已有记录冲突（版本、幂等键或状态），请刷新页面获取最新状态后再试。',
  VALIDATION_ERROR: '提交内容未通过校验，请按字段提示修正。',
  INVALID_REQUEST: '请求格式不被接受；如刚修改过页面，请刷新后重试。',
  UPLOAD_TOO_LARGE: '文件超过 50 MiB 上限（ZIP 另限 256 项、展开 50 MiB），请精简后再传。',
  INSUFFICIENT_COMPARABLE_SUBMISSIONS: '可参与匿名对比的作品不足，暂无法出题。',
  NO_NEW_PAIRS: '暂时没有新的可投配对，稍后再来看看。',
  NO_UNSEEN_PAIRS: '匿名候选作品已全部见过；可显式改用社区对比模式。',
  PAIR_EXPIRED: '这组配对已过期，请重新领取。',
  PAIR_SOURCE_KNOWN: '这组作品的身份已在别处揭晓，本票不再匿名有效；请换一组或结束本轮。',
  ROUND_CLOSED: '本轮已结束并揭晓，不能继续投票或推进；可开始新一轮。',
  INTERNAL_ERROR: '服务端出现未预期错误，请稍后再试；持续出现时请把 requestId 发给管理员。',
  NETWORK: '暂时无法连接服务，请检查网络后重试。',
};

// INVALID_REQUEST also carries specific upload validation failures, not only
// malformed HTTP requests. Keep those reasons instead of telling users to reload.
const REQUEST_ADVICE: Record<string, string> = {
  'Upload exceeds 50 MiB': '文件超过 50 MiB 上限，请精简后重新上传。',
  'Empty files are not accepted': '不能上传空文件，请检查文件内容后重试。',
  'Unsupported upload type; put source files in a ZIP archive': '不支持这种文件扩展名；源码请打包为 ZIP 后上传。',
  'Archive exceeds 256 entries': 'ZIP 内文件和文件夹合计超过 256 项。请只打包作品所需文件，去掉 node_modules 等依赖目录。',
  'Expanded archive exceeds 50 MiB': 'ZIP 解压后的总大小超过 50 MiB，请精简内容后重新打包。',
  'Paths must be relative ASCII paths without empty, dot or parent segments': 'ZIP 或资源路径不符合要求：当前仅支持英文、数字及 _ - . /，且须以字母、数字或下划线开头；不支持中文、空格、绝对路径或 .、.. 目录层级。请检查包内文件和文件夹名，并同步更新文件引用后重新打包。',
  'Duplicate or case-colliding archive path': 'ZIP 内有重名或仅大小写不同的文件、文件夹，请消除冲突后重新打包。',
  'Unsafe archive path': 'ZIP 内含越出作品目录的路径，请移除绝对路径或 ../ 路径后重新打包。',
  'Conflicting archive paths': 'ZIP 内文件与文件夹路径冲突，请检查同一路径是否既用作文件又用作目录。',
  'Invalid ZIP archive': '无法读取 ZIP，请确认文件未损坏，并重新压缩为未加密的标准 ZIP。',
  'Static sites may contain only HTML, CSS, JavaScript and supported local assets': '网页 ZIP 内含不支持的文件类型。请上传构建后的 HTML、CSS、JS、图片等静态资源；不要混入 .ts、.vue、.md 等源码或说明文件。',
};

/** 429 限流：优先使用服务端 Retry-After 秒数；读不到时给有限等待提示，不自动重发写请求。 */
function rateLimitMessage(e: ApiError): string {
  if (e.retryAfterSeconds !== undefined) {
    return `操作过于频繁，请等待约 ${e.retryAfterSeconds} 秒后再试。写操作不会自动重发，请到时手动重试。`;
  }
  return '操作过于频繁，请稍等片刻后手动重试。';
}

/**
 * 把错误转成面向用户的一段中文说明。
 * - 429 带等待秒数；已知业务码给操作建议；
 * - 其余 ApiError 保留服务端 message 与 code，不笼统说成「网络错误」；
 * - 非 ApiError（如断网 TypeError）按连接失败处理。
 */
export function describeError(e: unknown, fallback = '操作失败，请重试。'): string {
  if (e instanceof ApiError) {
    if (e.isRateLimited) return rateLimitMessage(e);
    if (e.message.startsWith('Missing required output file: ')) {
      return `缺少基准要求的文件：${e.message.slice('Missing required output file: '.length)}。请补齐后打包上传。`;
    }
    if (e.code === 'INVALID_REQUEST' && e.message && e.message !== 'Malformed request or unsupported field') {
      return REQUEST_ADVICE[e.message] ?? e.message;
    }
    const advice = CODE_ADVICE[e.code];
    if (advice) return advice;
    // 未知业务码：保留服务端原文，附 code 便于排查
    return `${e.message}（${e.code}）`;
  }
  if (e instanceof TypeError) return CODE_ADVICE['NETWORK']!;
  if (e instanceof Error && e.message) return e.message;
  return fallback;
}
