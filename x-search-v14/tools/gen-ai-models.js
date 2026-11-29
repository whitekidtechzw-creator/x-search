// Regenerates ai-models.json (the AI commands, system prompts and API list bundled in the Android app).
// Run:  node tools/gen-ai-models.js        (then rebuild the APK)
const fs = require('fs'), path = require('path');
const ai = require('../ai');
const commands = {};
for (const n of ai.NAMES) { const s = ai.SPECS[n]; commands[n] = { title: s.title, icon: s.icon, usage: s.usage, system: s.system || null, pollinations: ai.POL_MODEL[n] || 'openai' }; }
// {flat} = "system\n\nUser: question" (max 1800 chars), {user}/{system} are the raw parts. URLs are percent-encoded for you.
const providers = [
  { name: 'dreaded chatgpt4', only: ['chatgpt4', 'gpt4', 'chatgpt'], url: 'https://api.dreaded.site/api/chatgpt4?text={flat}', timeout: 25000 },
  { name: 'dreaded gemini', only: ['gemini'], url: 'https://api.dreaded.site/api/gemini?text={flat}', timeout: 25000 },
  { name: 'dreaded deepseek', only: ['deepseek'], url: 'https://api.dreaded.site/api/deepseek?text={flat}', timeout: 25000 },
  { name: 'siputzx deepseek', only: ['deepseek'], url: 'https://api.siputzx.my.id/api/ai/deepseek?text={flat}', timeout: 25000 },
  { name: 'siputzx code', only: ['aicode'], url: 'https://api.siputzx.my.id/api/ai/codegpt?prompt={user}', timeout: 30000 },
  { name: 'pollinations (model)', url: 'https://text.pollinations.ai/openai', body: 'openai', timeout: 40000 },
  { name: 'pollinations openai', url: 'https://text.pollinations.ai/openai', body: 'openai', model: 'openai', timeout: 40000 },
  { name: 'pollinations text', url: 'https://text.pollinations.ai/{user1500}?model={pm}&system={system400}&private=true', text: true, timeout: 40000 },
  { name: 'hostify grok', url: 'https://api.hostify.indevs.in/api/ai/grok', body: 'message', timeout: 30000 },
  { name: 'knight chat', url: 'https://knightbotapi.stream/api/ai/chat?apikey=knight&text={flat}&query={flat}', timeout: 40000 },
  { name: 'knight gpt', url: 'https://knightbotapi.stream/api/ai/gpt?apikey=knight&text={flat}&query={flat}', timeout: 40000 },
  { name: 'shizo gpt', url: 'https://api.shizo.top/ai/gpt?apikey=shizo&query={flat}', timeout: 30000 },
  { name: 'zell chatbot', url: 'https://zellapi.autos/ai/chatbot?text={flat}', timeout: 30000 },
  { name: 'vapis gemini', url: 'https://vapis.my.id/api/gemini?q={flat}', timeout: 30000 },
  { name: 'faa gemini', url: 'https://api-faa.my.id/faa/gemini-ai?text={flat}', timeout: 30000 },
  { name: 'hercai', url: 'https://hercai.onrender.com/v3/hercai?question={flat}', timeout: 30000 },
  { name: 'dreaded gemini (fallback)', url: 'https://api.dreaded.site/api/gemini?text={flat}', timeout: 25000 },
  { name: 'siputzx deepseek (fallback)', url: 'https://api.siputzx.my.id/api/ai/deepseek?text={flat}', timeout: 25000 }
];
const out = { version: 1, base: ai.BASE_SYSTEM, identity: '🤖 I am x-AI, the assistant built into x-search.\n\nCreated by WhiteKid Tech.', commands, providers };
const json = JSON.stringify(out, null, 1);
fs.writeFileSync(path.join(__dirname, '..', 'ai-models.json'), json);
fs.writeFileSync(path.join(__dirname, '..', 'android/app/src/main/assets/ai-models.json'), json);
console.log('commands:', Object.keys(commands).length, 'providers:', providers.length);
