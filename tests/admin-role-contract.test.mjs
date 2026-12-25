// Regression guard for admin role management: server-side safeguards, API route,
// page model, and the admin table role select.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const service = read('src/main/java/cn/qingxiu/service/AdminService.java');
const repository = read('src/main/java/cn/qingxiu/repository/AdminRepository.java');
const servlet = read('src/main/java/cn/qingxiu/web/AdminServlet.java');
const page = read('src/main/java/cn/qingxiu/web/PageServlet.java');
const jsp = read('src/main/webapp/WEB-INF/views/pages/admin.jsp');
const client = read('src/main/webapp/assets/js/admin.js');

test('AdminService role changes enforce self, role, last-admin and token revocation guards', () => {
  assert.ok(service.includes('public static void setUserRole('), 'setUserRole must exist');
  assert.ok(service.includes('CANNOT_CHANGE_OWN_ROLE'), 'must block changing own role');
  assert.ok(service.includes('BAD_ROLE'), 'must validate USER/ADMIN');
  assert.ok(service.includes('LAST_ADMIN') && service.includes('countOtherActiveAdmins'), 'must protect the last active admin');
  assert.ok(repository.includes('FOR UPDATE'), 'repository must lock the target user row');
  assert.ok(service.includes('findRoleForUpdate') && service.includes('updateRole('), 'role transaction must delegate to repository');
  assert.ok(service.includes('RememberService.revokeAll(targetId)'), 'must revoke remember tokens after role change');
  assert.ok(service.includes('requireAdmin(adminId)'), 'must re-check ADMIN role server-side');
});

test('admin role endpoint and UI are wired with confirmation and self-protection', () => {
  assert.ok(servlet.includes('users/\\\\d{1,18}/role'), 'AdminServlet must route /users/{id}/role');
  assert.ok(servlet.includes('AdminService.setUserRole(adminId, id, nextRole)'), 'servlet must call setUserRole');
  assert.ok(servlet.includes('Map.of("ok", true, "role", nextRole)'), 'servlet must return the updated role');
  assert.ok(page.includes('adminSelfId'), 'admin page model must expose the current admin id');
  assert.ok(jsp.includes('data-admin-role="${user.id}"'), 'admin table must render a role select');
  assert.ok(jsp.includes('value="USER"') && jsp.includes('value="ADMIN"'), 'role select must offer USER and ADMIN');
  assert.ok(jsp.includes('user.id eq adminSelfId') && jsp.includes('disabled title="不能修改当前站长自己的角色"'), 'current admin select must be disabled');
  assert.ok(jsp.includes('当前账号'), 'current admin row should not show a self-disable button');
  assert.ok(client.includes("admin/users/${encodeURIComponent(select.dataset.adminRole)}/role"), 'client must POST to the role endpoint');
  assert.ok(client.includes("select.value=previous"), 'failed/cancelled role change must restore the previous select value');
  assert.ok(client.includes('location.reload()'), 'successful role change should refresh the table');
});
