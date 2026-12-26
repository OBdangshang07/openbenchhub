<script setup lang="ts">
import SystemNotice from '@/components/SystemNotice.vue';
import { useAuthStore } from '@/stores/auth';

const auth = useAuthStore();
</script>

<template>
  <SystemNotice seal="禁" code="403" title="无权访问" detail="此处仅向管理员开放。当前账号没有执行此操作的权限。">
    <RouterLink to="/" class="btn seal">返回首页</RouterLink>
    <RouterLink v-if="auth.isAuthenticated" to="/me" class="btn">个人中心</RouterLink>
    <RouterLink v-else :to="{ name: 'login' }" class="btn">登录其他账号</RouterLink>
  </SystemNotice>
</template>
