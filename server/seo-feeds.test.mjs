import assert from 'node:assert/strict';
import { normalizeArticles, buildSitemap, buildNewsSitemap, buildRss, buildSeoFeeds, buildIndexNowPayload, submitIndexNow } from './seo-feeds.mjs';
const now=new Date('2026-12-26T12:00:00Z');
const arts=normalizeArticles([
 {id:'a1',title:'מודל חדש & AI',summary:'תקציר',bodyMarkdown:'גוף מלא עם פרטים',category:'models',publishedAtMs:now.getTime()-3600e3,updatedAtMs:now.getTime()-1800e3,imageUrl:'https://example.com/x.jpg',imageAlt:'מודל חדש',sourceUrl:'https://example.com/story',sourceName:'Example'},
 {id:'old',title:'ישן',summary:'ישן',category:'tools',publishedAtMs:now.getTime()-72*3600e3,imageKind:'illustration',imageUrl:'https://example.com/ill.jpg'},
 {id:'a1',title:'כפול',publishedAtMs:now.getTime()}]);
assert.equal(arts.length,2);
const sm=buildSitemap(arts,'https://gen-lang-client-0655823956.web.app',now);
assert.match(sm,/\/category\/models/); assert.match(sm,/\/about/); assert.match(sm,/image:image/); assert.match(sm,/\/article\/a1/);
assert.doesNotMatch(sm,/ill\.jpg/);
const news=buildNewsSitemap(arts,'https://gen-lang-client-0655823956.web.app',now);
assert.match(news,/news:publication/); assert.match(news,/\/article\/a1/); assert.doesNotMatch(news,/\/article\/old/);
const rss=buildRss(arts,'https://gen-lang-client-0655823956.web.app',now);
assert.match(rss,/content:encoded/); assert.match(rss,/media:thumbnail/); assert.match(rss,/<source /); assert.match(rss,/מודל חדש &amp; AI/);
const key='b3f376ab798b434fb829ee6df100e900';
const payload=buildIndexNowPayload(['https://gen-lang-client-0655823956.web.app/article/a1','https://evil.example/x'],'https://gen-lang-client-0655823956.web.app',key);
assert.equal(payload.urlList.length,1); assert.match(payload.keyLocation,new RegExp(key+'\\.txt$'));
const dry=await submitIndexNow(payload.urlList,{site:'https://gen-lang-client-0655823956.web.app',key});
assert.equal(dry.dryRun,true); assert.equal(dry.submitted,0);
let called=0; const sent=await submitIndexNow(payload.urlList,{site:'https://gen-lang-client-0655823956.web.app',key,dryRun:false,fetchImpl:async()=>{called++;return{status:202}}});
assert.equal(called,1); assert.equal(sent.submitted,1);
const feeds=buildSeoFeeds({articles:[{id:'b2',title:'כתבה אמיתית',summary:'תקציר',category:'ai',publishedAtMs:now.getTime()-60000}],site:'https://gen-lang-client-0655823956.web.app',now});
assert.equal(feeds.articleCount,1);
assert.match(feeds.sitemap,/\/article\/b2/); assert.match(feeds.newsSitemap,/\/article\/b2/); assert.match(feeds.rss,/כתבה אמיתית/);
assert.equal(buildSeoFeeds({articles:[]}).articleCount,0);
console.log('seo-feeds tests: 17/17 passed');
