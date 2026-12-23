package com.zjl.worklog.common.api;

/**
 * 分页参数统一收口（安全审计 M-5）。
 *
 * <p>所有列表接口共用同一套边界：
 * <ul>
 *   <li>page 最小 1，最大 {@link #MAX_PAGE}：防止 (page-1)*size 在 long 上溢出成负 offset；</li>
 *   <li>size 最小 1（非法值回落到默认 10），最大 {@link #MAX_SIZE}：防止一次拉全表拖垮数据库。</li>
 * </ul>
 * 上限刻意放宽到 200：前端导出/下拉场景偶尔需要大页，但绝不接受“无上限”。
 */
public final class PageParams {

    /** 单页最大条数 */
    public static final long MAX_SIZE = 200;

    /** 最大页码：与 MAX_SIZE 相乘后仍远小于 long 上限，offset 不会溢出 */
    public static final long MAX_PAGE = 1_000_000L;

    private PageParams() {
    }

    /** 归一化页码：小于 1 取 1，超过上限取上限 */
    public static long page(long page) {
        return page < 1 ? 1 : Math.min(page, MAX_PAGE);
    }

    /** 归一化页大小：小于 1 回落默认 10，超过上限取上限 */
    public static long size(long size) {
        return size < 1 ? 10 : Math.min(size, MAX_SIZE);
    }

    /** 计算偏移量：入参先归一化，保证结果非负且不溢出 */
    public static long offset(long page, long size) {
        return (page(page) - 1) * size(size);
    }
}
