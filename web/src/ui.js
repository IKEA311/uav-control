import { reactive } from "vue";

/* Toast：全局唯一队列，谁都能往里推。 */
export const toasts = reactive([]);
let seq = 0;

export function toast(msg, kind = "") {
  const id = ++seq;
  toasts.push({ id, msg, kind });
  setTimeout(() => {
    const i = toasts.findIndex(t => t.id === id);
    if (i >= 0) toasts.splice(i, 1);
  }, 3200);
}

/* 弹窗：只存「用哪个组件渲染」，内容由组件自己负责，省掉一堆 innerHTML 拼接。 */
export const modal = reactive({ open: false, title: "", component: null, props: {} });

export function openModal(title, component, props = {}) {
  modal.title = title;
  modal.component = component;
  modal.props = props;
  modal.open = true;
}

export function closeModal() {
  modal.open = false;
  modal.component = null;
  modal.props = {};
}
