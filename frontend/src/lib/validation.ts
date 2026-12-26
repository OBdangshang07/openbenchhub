/**
 * 认证相关前端校验：与服务端规则保持一致（AccountRules）。
 * login: 3–64 位 ASCII 字母/数字（首字符字母或数字，可含 _ -），大小写均可，服务端统一归一小写；
 * 新密码: 至少 6 个 Unicode 字符（Array.from 计数），至多 72 UTF-8 字节；
 * 登录与修改密码时的旧密码不套新密码下限（历史密码仍须能登录）。
 */

const LOGIN_RE = /^[a-z0-9][a-z0-9_-]{2,63}$/i;
/** 控制字符 / 格式字符 / 代理项，与 AccountRules.displayName 的拒绝集一致。 */
const DISPLAY_NAME_FORBIDDEN = /[\p{Cc}\p{Cf}\p{Cs}]/u;
const encoder = new TextEncoder();

export function passwordBytes(password: string): number {
  return encoder.encode(password).length;
}

export function loginError(login: string): string | null {
  if (!login) return '请填写账号 ID。';
  if (!LOGIN_RE.test(login)) return '账号 ID 须为 3–64 位 ASCII 字母或数字，首字符为字母或数字，可含 - 与 _。';
  return null;
}

/** 新密码校验（注册 / 修改密码共用）。恰好 6 个字符允许。 */
export function passwordError(password: string): string | null {
  if (!password) return '请填写密码。';
  if (Array.from(password).length < 6) return '密码至少 6 个字符。';
  const bytes = passwordBytes(password);
  if (bytes > 72) return `密码最多 72 个 UTF-8 字节（当前 ${bytes} 字节）。`;
  return null;
}

/** 显示名：1–40 个 Unicode 字符（Array.from 计数），去首尾空格，拒绝控制字符；可中文、可重复。 */
export function displayNameError(name: string): string | null {
  const value = name.trim();
  if (!value) return '请填写显示名。';
  if (Array.from(value).length > 40) return '显示名最多 40 个字符。';
  if (DISPLAY_NAME_FORBIDDEN.test(value)) return '显示名不能包含控制字符。';
  return null;
}
