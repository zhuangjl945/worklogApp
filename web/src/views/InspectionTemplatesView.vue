<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { CollectionTag, Plus } from '@element-plus/icons-vue'
import {
  inspectionTemplateTree,
  inspectionGroupCreate,
  inspectionGroupUpdate,
  inspectionItemCreate,
  inspectionItemUpdate
} from '../api/inspection'

const loading = ref(false)
const saving = ref(false)
const tree = ref([])
const activeGroups = ref([])

const groupDialog = reactive({ visible: false, mode: 'create', id: null, groupName: '', sortOrder: 0, enabled: 1 })
const itemDialog = reactive({
  visible: false, mode: 'create', id: null,
  groupId: null, subgroupName: '', itemName: '', checkPoints: '', valueUnit: '', sortOrder: 0, enabled: 1
})

async function load() {
  loading.value = true
  try {
    const resp = await inspectionTemplateTree(false)
    tree.value = resp.data || []
    if (!activeGroups.value.length) {
      activeGroups.value = tree.value.map((g) => g.id)
    }
  } catch (e) {
    ElMessage.error(e?.message || '加载巡检模板失败')
  } finally {
    loading.value = false
  }
}

function openGroupCreate() {
  Object.assign(groupDialog, { visible: true, mode: 'create', id: null, groupName: '', sortOrder: tree.value.length + 1, enabled: 1 })
}

function openGroupEdit(g) {
  Object.assign(groupDialog, { visible: true, mode: 'edit', id: g.id, groupName: g.groupName, sortOrder: g.sortOrder, enabled: g.enabled })
}

async function saveGroup() {
  if (!groupDialog.groupName.trim()) {
    ElMessage.warning('请输入分组名称')
    return
  }
  saving.value = true
  try {
    const payload = { groupName: groupDialog.groupName.trim(), sortOrder: groupDialog.sortOrder, enabled: groupDialog.enabled }
    if (groupDialog.mode === 'create') {
      await inspectionGroupCreate(payload)
    } else {
      await inspectionGroupUpdate(groupDialog.id, payload)
    }
    ElMessage.success('保存成功')
    groupDialog.visible = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggleGroup(g) {
  try {
    await inspectionGroupUpdate(g.id, { groupName: g.groupName, enabled: g.enabled === 1 ? 0 : 1 })
    ElMessage.success('操作成功')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

function openItemCreate(g) {
  Object.assign(itemDialog, {
    visible: true, mode: 'create', id: null,
    groupId: g.id, subgroupName: '', itemName: '', checkPoints: '', valueUnit: '',
    sortOrder: (g.items?.length || 0) + 1, enabled: 1
  })
}

function openItemEdit(row) {
  Object.assign(itemDialog, {
    visible: true, mode: 'edit', id: row.id,
    groupId: row.groupId, subgroupName: row.subgroupName || '', itemName: row.itemName, checkPoints: row.checkPoints || '',
    valueUnit: row.valueUnit || '', sortOrder: row.sortOrder, enabled: row.enabled
  })
}

async function saveItem() {
  if (!itemDialog.itemName.trim()) {
    ElMessage.warning('请输入巡检项名称')
    return
  }
  if (!itemDialog.groupId) {
    ElMessage.warning('请选择所属分组')
    return
  }
  saving.value = true
  try {
    const payload = {
      groupId: itemDialog.groupId,
      subgroupName: itemDialog.subgroupName || '其他检查',
      itemName: itemDialog.itemName.trim(),
      // 后端动态更新对 null 跳过不写：清空要点/单位要传空串才能真正落库
      checkPoints: itemDialog.checkPoints || '',
      valueUnit: itemDialog.valueUnit || '',
      sortOrder: itemDialog.sortOrder,
      enabled: itemDialog.enabled
    }
    if (itemDialog.mode === 'create') {
      await inspectionItemCreate(payload)
    } else {
      await inspectionItemUpdate(itemDialog.id, payload)
    }
    ElMessage.success('保存成功')
    itemDialog.visible = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggleItem(row) {
  try {
    await inspectionItemUpdate(row.id, { groupId: row.groupId, subgroupName: row.subgroupName || '其他检查', itemName: row.itemName, enabled: row.enabled === 1 ? 0 : 1 })
    ElMessage.success('操作成功')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <div class="toolbar">
      <div class="titleWrap">
        <el-icon class="titleIcon"><CollectionTag /></el-icon>
        <div class="title">巡检模板维护</div>
      </div>
      <el-button type="primary" :icon="Plus" @click="openGroupCreate">新增分组</el-button>
    </div>

    <div class="content">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="停用分组或巡检项后，新的巡检单不再包含该项；已提交的历史巡检单按提交时快照展示，不受影响。删除即停用，不做物理删除。"
        style="margin-bottom: 12px"
      />
      <el-collapse v-model="activeGroups">
        <el-collapse-item v-for="g in tree" :key="g.id" :name="g.id">
          <template #title>
            <span class="groupTitle">
              {{ g.groupName }}
              <el-tag v-if="g.enabled !== 1" type="info" size="small">已停用</el-tag>
              <span class="groupCount">{{ g.items?.length || 0 }} 项</span>
            </span>
          </template>
          <div class="groupActions">
            <el-button size="small" @click.stop="openItemCreate(g)">新增巡检项</el-button>
            <el-button size="small" @click.stop="openGroupEdit(g)">编辑分组</el-button>
            <el-button size="small" :type="g.enabled === 1 ? 'warning' : 'success'" @click.stop="toggleGroup(g)">
              {{ g.enabled === 1 ? '停用分组' : '启用分组' }}
            </el-button>
          </div>
          <el-table :data="g.items || []" size="small" border>
            <el-table-column prop="sortOrder" label="排序" width="70" align="center" />
            <el-table-column prop="subgroupName" label="二级分组" min-width="130" />
            <el-table-column prop="itemName" label="巡检项" min-width="160" />
            <el-table-column prop="checkPoints" label="巡检要点" min-width="260" show-overflow-tooltip />
            <el-table-column prop="valueUnit" label="数值单位" width="90" align="center" />
            <el-table-column label="状态" width="80" align="center">
              <template #default="{ row }">
                <el-tag :type="row.enabled === 1 ? 'success' : 'info'" size="small">
                  {{ row.enabled === 1 ? '启用' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="140" align="center">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="openItemEdit(row)">编辑</el-button>
                <el-button link :type="row.enabled === 1 ? 'warning' : 'success'" size="small" @click="toggleItem(row)">
                  {{ row.enabled === 1 ? '停用' : '启用' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-collapse-item>
      </el-collapse>
    </div>

    <el-dialog v-model="groupDialog.visible" :title="groupDialog.mode === 'create' ? '新增分组' : '编辑分组'" width="420px">
      <el-form label-width="80px">
        <el-form-item label="分组名称" required>
          <el-input v-model="groupDialog.groupName" maxlength="50" placeholder="如：机房环境" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="groupDialog.sortOrder" :min="0" :max="999" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="groupDialog.enabled" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="groupDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveGroup">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="itemDialog.visible" :title="itemDialog.mode === 'create' ? '新增巡检项' : '编辑巡检项'" width="520px">
      <el-form label-width="80px">
        <el-form-item label="所属分组" required>
          <el-select v-model="itemDialog.groupId" style="width: 100%">
            <el-option v-for="g in tree" :key="g.id" :value="g.id" :label="g.groupName" />
          </el-select>
        </el-form-item>
        <el-form-item label="巡检项" required>
          <el-input v-model="itemDialog.itemName" maxlength="100" placeholder="如：UPS 运行与负载" />
        </el-form-item>
        <el-form-item label="二级分组">
          <el-input v-model="itemDialog.subgroupName" maxlength="50" placeholder="如：环境状态、供配电设备" />
        </el-form-item>
        <el-form-item label="巡检要点">
          <el-input v-model="itemDialog.checkPoints" type="textarea" :rows="2" maxlength="500" placeholder="检查内容与判断标准" />
        </el-form-item>
        <el-form-item label="数值单位">
          <el-input v-model="itemDialog.valueUnit" maxlength="20" placeholder="如 %、℃；留空为纯三态判断项" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="itemDialog.sortOrder" :min="0" :max="999" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="itemDialog.enabled" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="itemDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveItem">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page { padding: 16px; }
.toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.titleWrap { display: flex; align-items: center; }
.titleIcon { font-size: 20px; margin-right: 8px; color: var(--el-color-primary); }
.title { font-size: 18px; font-weight: 600; }
.groupTitle { display: flex; align-items: center; gap: 8px; font-weight: 600; }
.groupCount { color: var(--el-text-color-secondary); font-size: 12px; font-weight: 400; }
.groupActions { margin-bottom: 8px; }
</style>
