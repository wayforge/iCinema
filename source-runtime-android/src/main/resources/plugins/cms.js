/* iCinema CMS adapter protocol 1. Trusted bundled source, no platform DTOs leave this file. */
var plugin = {
    key: 'cms',
    apiVersion: 1,
    version: '1.0.0',
    request: function (op, args) {
        var q = { ac: op === 'categories' ? 'list' : 'detail' };
        if (op === 'categories') q.t = '0';
        else {
            q.pg = String(args.page || 1);
            q.limit = '5';
            if (op === 'search') q.wd = args.keyword;
            if (op === 'browse' && args.categoryId != null) q.t = args.categoryId;
            if (op === 'detail' || op === 'resolve') q.ids = args.id;
        }
        return { path: 'api.php/provide/vod/', query: q };
    },
    parse: function (op, args, body) {
        var response = JSON.parse(body);
        if (integer(response.code) !== 1) return { error: 'REMOTE' };
        if (op === 'categories') {
            return array(response.class == null ? response.list : response.class).map(function (c) {
                return { id: id(c.type_id), name: required(c.type_name), parentId: c.type_pid == null || Number(c.type_pid) === 0 ? null : id(c.type_pid) };
            });
        }
        var list = array(response.list);
        if (op === 'detail' || op === 'resolve') {
            var found = list.find(function (v) { return String(v.vod_id) === args.id; });
            if (!found) return { error: 'NOT_FOUND' };
            var detail = details(found);
            if (op === 'detail') return detail;
            var option = detail.options.find(function (o) { return o.id === args.optionId; });
            var episode = option && option.episodes.find(function (e) { return e.id === args.episodeId; });
            if (!episode) return { error: 'NOT_FOUND' };
            return episode.resource || { error: 'UNSUPPORTED' };
        }
        var current = args.page || 1;
        var next = null;
        if (response.pagecount != null) {
            var pages = integer(response.pagecount);
            if (pages < 0) throw new Error('Invalid page count');
            if (current < pages) next = { kind: 'number', value: current + 1 };
        } else if (list.length) next = { kind: 'number', value: current + 1 };
        return { items: list.map(card), next: next };
    }
};

function array(value) { if (!Array.isArray(value)) throw new Error('Missing array'); return value; }
function required(value) { if (typeof value !== 'string' || !value.trim()) throw new Error('Missing text'); return value.trim(); }
function text(value) { return value == null || String(value).trim() === '' ? null : String(value).trim(); }
function integer(value) {
    if (typeof value !== 'number' && (typeof value !== 'string' || !/^-?\d+$/.test(value))) throw new Error('Invalid integer');
    var result = Number(value);
    if (!Number.isSafeInteger(result)) throw new Error('Invalid integer');
    return result;
}
function id(value) {
    if ((typeof value !== 'number' && typeof value !== 'string') || !/^\d+$/.test(String(value)) || Number(value) <= 0) throw new Error('Invalid id');
    if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error('Unsafe id');
    return String(value);
}
function people(value) { return value == null ? [] : String(value).split(/[,，/]/).map(function (v) { return v.trim(); }).filter(Boolean); }
function card(v) {
    var count = v.vod_total == null || v.vod_total === '' ? null : integer(v.vod_total);
    if (count != null && (!Number.isInteger(count) || count < 0)) throw new Error('Invalid count');
    return { id: id(v.vod_id), title: required(v.vod_name), posterUrl: text(v.vod_pic), thumbnailUrl: text(v.vod_pic_thumb),
        year: text(v.vod_year), categoryId: v.type_id == null || Number(v.type_id) === 0 ? null : id(v.type_id), kind: text(v.type_name), total: count };
}
function resource(url) {
    return /^https?:\/\/[^\s/?#@]+(?::\d+)?\/[^\s?#]*\.m3u8(?:[?#].*)?$/i.test(url) ? { url: url, mediaType: 'HLS' } : null;
}
function details(v) {
    var names = String(v.vod_play_from || '').split('$$$');
    var groups = String(v.vod_play_url || '').split('$$$');
    var options = [];
    names.forEach(function (name, index) {
        name = name.trim();
        if (!name) return;
        var episodes = [];
        String(groups[index] || '').split('#').forEach(function (raw, order) {
            var at = raw.indexOf('$');
            if (at < 0) return;
            var title = raw.slice(0, at).trim() || '第' + (order + 1) + '集';
            episodes.push({ id: String(order), title: title, order: order, resource: resource(raw.slice(at + 1).trim()) });
        });
        if (episodes.length) options.push({ id: String(index) + ':' + name, name: name, episodes: episodes });
    });
    return { card: card(v), summary: text(v.vod_content), actors: people(v.vod_actor), directors: people(v.vod_director), area: text(v.vod_area), options: options };
}
