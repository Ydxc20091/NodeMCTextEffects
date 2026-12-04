const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const path = require('node:path');
const modules = process.env.TEXTFX_PROTOCOL_MODULES;
const load = name => require(modules ? path.resolve(modules, name) : name);
const mc = load('minecraft-protocol');
const nbt = load('prismarine-nbt');

const port = Number(process.argv[2]);
const version = process.argv[3];
const integrations = process.argv[4] === 'integrations';
const checks = [];
const sessions = [];
const wait = async (name, test) => {
    for (let i = 0; i < 150; i++) {
        if (test()) { checks.push(name); return; }
        if (sessions.some(s => s.errors.length)) break;
        await new Promise(done => setTimeout(done, 100));
    }
    throw Error(name + ' ' + JSON.stringify(sessions.map(s => ({name:s.name, recent:s.received.slice(-8), errors:s.errors}))));
};
function parse(component) {
    if (typeof component === 'string') {
        try { return JSON.parse(component); } catch { return component; }
    }
    if (component?.type && Object.hasOwn(component, 'value')) return nbt.simplify(component);
    return component;
}
function parts(node, color) {
    if (typeof node === 'string') return [{text:node, color}];
    if (Array.isArray(node)) return node.flatMap(child => parts(child, color));
    if (!node) return [];
    return [node.text ?? node[''] ?? '', node.extra ?? [], node.with ?? []].flatMap(child => parts(child, node.color ?? color));
}
function seen(session, after, phrase, color, kind) {
    return session.received.slice(after).some(packet =>
        (!kind || packet.kind === kind) &&
        parts(packet.component).some(line => line.text.includes(phrase) && (!color || line.color?.toLowerCase() === color)));
}
function connect(name, accept) {
    const c = mc.createClient({host:'127.0.0.1', port, username:name, version, auth:'offline'});
    const s = {c, name, received:[], errors:[], downloads:[], slots:[], joined:false};
    sessions.push(s);
    const record = (kind, value) => s.received.push({kind, component:parse(value)});
    c.on('login', () => { s.joined = true; });
    c.on('position', packet => c.write('teleport_confirm', {teleportId:packet.teleportId}));
    c.on('error', e => s.errors.push(String(e)));
    c.on('kick_disconnect', x => s.errors.push(JSON.stringify(x)));
    c.on('disconnect', x => s.errors.push(JSON.stringify(x)));
    c.on('system_chat', packet => record(packet.isActionBar ? 'actionbar' : 'chat', packet.content));
    c.on('player_chat', packet => {
        record('chat', packet.unsignedChatContent ?? packet.unsignedContent ?? packet.plainMessage ?? packet.message);
    });
    c.on('set_title_text', packet => record('title', packet.text ?? packet.content));
    c.on('action_bar', packet => record('actionbar', packet.text ?? packet.content));
    c.on('set_action_bar_text', packet => record('actionbar', packet.text ?? packet.content));
    const slot = packet => s.slots.push(JSON.stringify(packet, (key, value) =>
        typeof value === 'bigint' ? value.toString() : value));
    if (integrations) {
        c.on('set_slot', slot);
        c.on('set_player_inventory', slot);
        c.on('window_items', slot);
    }
    c.on('add_resource_pack', async packet => {
        try {
            if (!packet.url.endsWith('/fixture.zip')) {
                c.write('resource_pack_receive', {uuid:packet.uuid, result:1});
                return;
            }
            if (accept) {
                const response = await fetch(packet.url);
                assert.equal(response.status, 200);
                const bytes = Buffer.from(await response.arrayBuffer());
                assert.equal(crypto.createHash('sha1').update(bytes).digest('hex'), packet.hash);
                for (const result of [3,4,0]) c.write('resource_pack_receive', {uuid:packet.uuid, result});
            } else {
                c.write('resource_pack_receive', {uuid:packet.uuid, result:1});
            }
            s.downloads.push(accept);
        } catch (error) { s.errors.push(String(error)); }
    });
    return s;
}
async function main() {
    const a = connect('FxTester', true);
    const b = connect('FxStill', false);
    await wait('two ordinary protocol clients joined', () => a.joined && b.joined);
    const start = a.received.length;
    a.c.chat('/textfx preview tremor');
    await wait('before pack success preview uses still red', () => seen(a, start, '别下去','#9d2430'));
    a.c.chat('/textfx pack request');
    b.c.chat('/textfx pack request');
    await wait('verified actual download while other player declined', () => a.downloads.length && b.downloads.length);
    const ai = a.received.length, bi = b.received.length;
    a.c.chat('/textfx preview tremor');
    b.c.chat('/textfx preview tremor');
    await wait('same preset uses marker only for matching pack success', () =>
        seen(a, ai, '别下去','#fc0cf8') && seen(b, bi, '别下去','#9d2430'));
    let i = a.received.length;
    a.c.chat('/textfx preview tremor title');
    await wait('title preserves full RGB', () => seen(a,i,'别下去','#fc0cf8','title'));
    i = a.received.length;
    a.c.chat('/textfx preview tremor actionbar');
    await wait('actionbar preserves full RGB', () => seen(a,i,'别下去','#fc0cf8','actionbar'));
    i = a.received.length;
    const j = b.received.length;
    a.c.chat('<fx:tremor>GlowCheck</fx>');
    await wait('Paper renderers preserve per-viewer chat fallback', () => seen(a,i,'GlowCheck','#fc0cf8') && seen(b,j,'GlowCheck','#9d2430'));
    i = a.received.length;
    const k = b.received.length;
    b.c.chat('<fx:tremor>PlainCheck</fx>');
    await wait('players lacking permission see literal tag', () => seen(a,i,'<fx:tremor>PlainCheck</fx>') && seen(b,k,'<fx:tremor>PlainCheck</fx>'));
    if (integrations) {
        i = a.received.length;
        a.c.chat('/papi parse FxTester %nodemctextfx_start_tremor%PAPI_MARK%nodemctextfx_end%');
        await wait('active PlaceholderAPI returns a standard color tag', () =>
            seen(a, i, '<color:#fc0cf8>PAPI_MARK</color>'));
        const offset = a.slots.length;
        a.c.chat('/ce item give FxTester textfx_verify:paper 1');
        await wait('CraftEngine emitted item name with the exact RGB marker', () =>
            a.slots.slice(offset).some(packet => packet.includes('CE_MARK') && packet.toLowerCase().includes('#fc0cf8')));
    }
    i = a.received.length;
    a.c.chat('/textfx motion off');
    await wait('player reduces motion', () => seen(a,i,'动效显示已设为静态'));
    i = a.received.length;
    a.c.chat('/textfx preview tremor');
    await wait('motion setting overrides accepted pack', () => seen(a,i,'别下去','#9d2430'));
    console.log(JSON.stringify(checks));
}
main().catch(error => { console.error(error); process.exitCode = 1; }).finally(() => {
    for (const session of sessions) session.c.end();
});
