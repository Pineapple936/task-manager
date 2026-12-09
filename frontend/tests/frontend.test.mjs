import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
// Test the actual helper declarations in App.js without loading React or JSX.
const read = file => readFile(new URL('../' + file, import.meta.url), 'utf8');
const app = await read('src/App.js');
const start = app.indexOf('// Серверные запросы, маршруты и вспомогательные функции задач.');
const end = app.indexOf('// Компоненты интерфейса.');
assert.ok(start >= 0 && end > start);
const helpers = app.slice(start, end) + '\nexport { api, fetchTaskList, workspacePaths, resolvePage, serverSortFields, sortClientTasks, planChain, planDependencyChanges, relativeEdges, relativeRemovals, dependencyChoiceAllowed, insertDependencyChoice, orderDependencyGroup, checkDependencyPermissions, writeDependencyChanges, directLinks, recommendedPath, taskListPath, topPriorityPath, localDateTime, deadlineBoundary };';
const { api, fetchTaskList, workspacePaths, resolvePage, serverSortFields, sortClientTasks, planChain, planDependencyChanges, relativeEdges, relativeRemovals, dependencyChoiceAllowed, insertDependencyChoice, orderDependencyGroup, checkDependencyPermissions, writeDependencyChanges, directLinks, recommendedPath, taskListPath, topPriorityPath, localDateTime, deadlineBoundary } = await import('data:text/javascript;base64,' + Buffer.from(helpers).toString('base64'));
const css = await read('src/App.css');
const json = (body, status=200) => new Response(JSON.stringify(body), {status,headers:{'Content-Type':'application/json'}});
const task = (id, dependencies=[]) => ({id, name:'Задача '+id, dependencies:dependencies.map(id=>({id})),tags:[]});

test('guests go to login; valid routes remain available to signed-in users',()=>{
  for(const path of [...Object.values(workspacePaths),'/app/tasks/12','/missing']) assert.equal(resolvePage(path,false),'/login');
  assert.equal(resolvePage('/register',false),'/register');
  for(const path of [...Object.values(workspacePaths),'/app/tasks/12']) assert.equal(resolvePage(path,true),path);
  assert.equal(resolvePage('/missing',true),workspacePaths.tasks);
});
test('the existing personal sort route keeps server default algorithm',()=>{
  const params=new URLSearchParams({sortBy:'NAME',direction:'DESC',tagIds:'7'});
  const url=new URL(taskListPath(params,null,'MERGE'),'http://localhost');
  assert.equal(url.pathname,'/tasks');assert.equal(url.searchParams.get('algorithm'),null);
  assert.equal(url.searchParams.get('tagIds'),'7');assert.equal(url.searchParams.get('direction'),'DESC');
});
test('existing administrator algorithm selection is unchanged',()=>{
  const url=new URL(taskListPath(new URLSearchParams({sortBy:'DEADLINE'}),9,'QUICK'),'http://localhost');
  assert.equal(url.pathname,'/admin/tasks');assert.equal(url.searchParams.get('userId'),'9');assert.equal(url.searchParams.get('algorithm'),'QUICK');
  assert.equal(topPriorityPath(5,null,'BST'),'/tasks/top-priority?n=5');
});
test('client sorts dates in both directions, keeps nulls last without mutating input',()=>{
  const rows=[{id:1,createdAt:'2030-01-03T00:00:00Z'},{id:2,createdAt:null},{id:3,createdAt:'2030-01-01T00:00:00Z'}];
  assert.deepEqual(sortClientTasks(rows,'CREATED_AT','ASC').map(t=>t.id),[3,1,2]);
  assert.deepEqual(sortClientTasks(rows,'CREATED_AT','DESC').map(t=>t.id),[1,3,2]);
  assert.deepEqual(rows.map(t=>t.id),[1,2,3]);
});
test('client sorts tag names in both directions; empty tags remain last',()=>{
  const rows=[{id:1,tags:[{name:'Я'}]},{id:2,tags:[]},{id:3,tags:[{name:'А'}]}];
  assert.deepEqual(sortClientTasks(rows,'TAGS','ASC').map(t=>t.id),[3,1,2]);
  assert.deepEqual(sortClientTasks(rows,'TAGS','DESC').map(t=>t.id),[1,3,2]);
  assert.equal(sortClientTasks(rows,'','ASC'),rows);
  assert.deepEqual([...serverSortFields],['PRIORITY','DEADLINE','NAME']);
});
for(const n of [6,10,100]) test(`chain of ${n} tasks is not limited to five`,()=>{
  const ids=Array.from({length:n},(_,i)=>i+1);
  assert.deepEqual(planChain(ids,ids.map(id=>task(id))),ids.slice(1).map((id,i)=>({taskId:id,dependencyId:ids[i]})));
});
test('chains skip duplicate links and reject cycles and invalid selections',()=>{
  assert.deepEqual(planChain([1,2],[task(1),task(2,[1])]),[]);
  assert.throws(()=>planChain([1,2],[task(1,[3]),task(3,[2]),task(2)]),/цикл/);
  assert.throws(()=>planChain([1,1],[task(1)]),/разных/);
  assert.throws(()=>planChain([1,2],[task(1)]),/недоступна/);
  assert.throws(()=>planChain([1],[task(1)]),/двух/);
});
test('recommendations distinguish all tasks and arbitrary selections',()=>{
  assert.equal(recommendedPath(),'/tasks/recommended');
  const ids=[8,2,10,9,3,4,5,6];
  const url=new URL(recommendedPath(ids),'http://localhost');
  assert.equal(url.searchParams.get('taskIds'),ids.join(','));
  assert.throws(()=>recommendedPath([]),/хотя бы одну/);
});
test('task details request reads complete multiline description',async t=>{
  const description='Первая строка\nВторая строка\n'+'длинный текст '.repeat(100);
  t.mock.method(globalThis,'fetch',async(path,options)=>{assert.equal(path,'/tasks/4');assert.equal(options.method,'GET');assert.equal(options.credentials,'same-origin');return json({id:4,description});});
  assert.equal((await api('/tasks/4')).description,description);
});
test('delete request uses real server endpoint and no request body',async t=>{
  t.mock.method(globalThis,'fetch',async(path,options)=>{assert.equal(path,'/tasks/4');assert.equal(options.method,'DELETE');assert.equal(options.body,undefined);return new Response(null,{status:204});});
  assert.equal(await api('/tasks/4','DELETE'),null);
});
test('server denial is retained instead of reporting success',async t=>{
  t.mock.method(globalThis,'fetch',async()=>json({message:'Нет права удаления'},403));
  await assert.rejects(api('/tasks/4','DELETE'),err=>err.status===403&&err.message==='Нет права удаления');
});
test('API forwards cancellation and preserves AbortError',async t=>{
  const controller=new AbortController();
  t.mock.method(globalThis,'fetch',async(path,options)=>{assert.equal(options.signal,controller.signal);return new Promise((resolve,reject)=>options.signal.addEventListener('abort',()=>reject(new DOMException('Aborted','AbortError')),{once:true}));});
  const pending=fetchTaskList('/tasks/search?name=work',controller.signal);controller.abort();
  await assert.rejects(pending,err=>err.name==='AbortError');
});
test('list result preserves server recommendation order',async t=>{
  const result=[task(3),task(1),task(2)];
  t.mock.method(globalThis,'fetch',async()=>json({result,executionTimeMs:.25}));
  assert.deepEqual(await fetchTaskList('/tasks/recommended'),{tasks:result,executionTimeMs:.25});
});
test('multipart import does not set JSON content type',async t=>{
  const data=new FormData();data.append('file',new Blob(['[]'],{type:'application/json'}),'tasks.json');
  t.mock.method(globalThis,'fetch',async(path,options)=>{assert.equal(path,'/tasks/import');assert.equal(options.method,'POST');assert.equal(options.body,data);assert.equal(options.headers['Content-Type'],undefined);return new Response(null,{status:204});});
  await api('/tasks/import','POST',data);
});
test('date conversions preserve local calendar date and create ISO instants',()=>{
  assert.equal(localDateTime(null),'');assert.equal(localDateTime(new Date(2030,0,2,13,5).toISOString()),'2030-01-02T13:05');
  assert.equal(new Date(deadlineBoundary('2030-01-02',false)).getHours(),0);
  assert.equal(new Date(deadlineBoundary('2030-01-02',true)).getHours(),23);
});
// Static UI contracts, not browser tests.
test('delete button is rendered unconditionally in the list and invokes permission check',()=>{
  assert.match(app,/<button type="button" className="danger-action" disabled=\{busy \|\| checkingPermission !== null \|\| \(user\.role/);
  assert.match(app,/onClick=\{\(\) => runCardAction\(task, 'delete'\)\}>Удалить<\/button>/);
  assert.match(app,/if \(action === 'delete'\) setDeleteTask\(task\)/);
  assert.match(app,/deleteTask && <ConfirmDialog/);
});
test('description has explicit toggle, preserves text layout and uses real detail request',()=>{
  assert.match(app,/function TaskDescription/);assert.match(app,/aria-expanded=\{open\}/);
  assert.match(app,/api\('\/tasks\/' \+ taskId, 'GET', undefined, controller.signal\)/);
  assert.match(app,/result\.description\?\.trim\(\) \? result\.description/);
  assert.match(app,/setDescriptionRevision\(n => n \+ 1\)/);
  assert.match(css,/\.note\s*\{[^}]*white-space:\s*pre-wrap/);
  assert.match(app,/<h2 className="task-name">\{task\.name\}<\/h2>/);
});
test('search and sort remain visible without the postponed role gate',()=>{
  assert.match(app,/<section className="task-search" aria-labelledby="search-heading">/);
  assert.doesNotMatch(app,/adminUserId != null && <section className="task-tool"/);
  assert.match(app,/const name = query\.trim\(\)/);
  assert.match(app,/request !== requestNumber\.current/);
});
test('statistics has one segmented bar with tooltip and no Bootstrap dependency',async()=>{
  assert.match(app,/className="priority-bar"/);assert.match(app,/const priorityColors = \[/);
  assert.match(app,/className="priority-tip"/);
  const pkg=JSON.parse(await read('package.json'));
  assert.equal(pkg.dependencies.bootstrap,undefined);
});
for(const n of [10,100]) test(`import test data contains ${n} valid task records`,async()=>{
  const rows=JSON.parse(await read(`test-data/tasks-${n}.json`));
  assert.equal(rows.length,n);assert.ok(rows.every(t=>t.name&&t.deadline&&Number.isFinite(Date.parse(t.deadline))));
  const lines=(await read(`test-data/tasks-${n}.csv`)).trim().split(/\r?\n/);
  assert.equal(lines.length,n+1);
});


test('direct links distinguish predecessors, successors and unrelated tasks',()=>{
  const rows=[task(1),task(2,[1]),task(3,[2]),task(4),task(5,[2]),task(6,[3])];
  const links=directLinks(rows[1], rows);
  assert.deepEqual(links.before.map(x=>x.id),[1]);
  assert.deepEqual(links.after.map(x=>x.id),[3,5]);
  assert.deepEqual(directLinks(rows[3],rows),{before:[],after:[]});
});
test('direct links keep existing predecessor even when not in accessible task list',()=>{
  const current=task(2,[1,1]);
  assert.deepEqual(directLinks(current,[current]).before.map(x=>x.id),[1]);
});
test('link dialog shows saved edges separately and prevents selecting duplicate direct links',()=>{
  assert.match(app,/checked=\{existing.has\(item.id\) \|\| selected.includes\(item.id\)\}/);
  assert.match(app,/disabled=\{busy \|\| existing.has\(item.id\) \|\| unavailable\}/);
  assert.match(app,/const addable = choices.filter\(item => candidates.get\(item.id\)/);
  assert.match(app,/Выполнить до этой задачи/);assert.match(app,/Выполнить после этой задачи/);
});
test('collaboration section is present in shared form, with owner or admin gate for writes',()=>{
  assert.match(app,/<legend>Совместное выполнение<\/legend>/);
  assert.match(app,/const canManageMembers = !task \|\| user.role === 'ADMIN'/);
  assert.match(app,/canManageMembers \? <>/);
  assert.match(app,/api\(base \+ '\/members', 'POST'/);
});

// Independent dependencies, optional strict groups, and quick status / link disclosure.
test('unordered predecessors and successors do not link one another',()=>{
  assert.deepEqual(relativeEdges(4,[1,2],[5,6]),[{taskId:4,dependencyId:1},{taskId:4,dependencyId:2},{taskId:5,dependencyId:4},{taskId:6,dependencyId:4}]);
  assert.deepEqual(relativeEdges(4,[1,2],[5,6],true,false).slice(4),[{taskId:2,dependencyId:1}]);
  assert.deepEqual(relativeEdges(4,[1,2],[5,6],false,true).slice(4),[{taskId:6,dependencyId:5}]);
  assert.deepEqual(relativeEdges(4,[],[]),[]);
});
test('mixed order supports more than five tasks and skips existing links',()=>{
  const ids=Array.from({length:10},(_,i)=>i+1);
  const rows=[...ids.map(id=>task(id)),task(20,[1])];
  const result=planDependencyChanges(rows,relativeEdges(20,ids,[],true,false));
  assert.equal(result.additions.length,18);
  assert.ok(!result.additions.some(e=>e.taskId===20&&e.dependencyId===1));
});
test('explicit removals preserve other existing edges and allow reversing a link',()=>{
  const rows=[task(1),task(2,[1]),task(3,[2])];
  const remove=relativeRemovals(2,[1],[3],[],[3]);
  assert.deepEqual(remove,[{taskId:2,dependencyId:1}]);
  const plan=planDependencyChanges(rows,relativeEdges(2,[],[1,3]),remove);
  assert.deepEqual(plan,{additions:[{taskId:1,dependencyId:2}],removals:remove});
  assert.throws(()=>planDependencyChanges(rows,relativeEdges(1,[3],[])),/цикл/);
});
test('creation uses temporary anchor only in the planner and actual ID in requests',async t=>{
  const plan=planDependencyChanges([task(0),task(1),task(2)],relativeEdges(0,[1],[2]));
  const calls=[];
  t.mock.method(globalThis,'fetch',async(path,options)=>{calls.push([path,options.method]);return new Response(null,{status:204});});
  await writeDependencyChanges(plan,0,9);
  assert.deepEqual(calls,[['/tasks/9/dependencies/1','POST'],['/tasks/2/dependencies/9','POST']]);
});
test('permission check refuses changes to a reader task before writing links',async t=>{
  t.mock.method(globalThis,'fetch',async(path,options)=>{assert.equal(path,'/tasks/2');assert.equal(options.method,'GET');return json({name:'Чужая задача',members:[{userId:8,role:'viewer'}]});});
  await assert.rejects(checkDependencyPermissions({additions:[{taskId:2,dependencyId:1}],removals:[]},{id:8,role:'USER'}),/Нет прав/);
});
test('writes stop on server failure and report partial completion',async t=>{
  let count=0;
  t.mock.method(globalThis,'fetch',async()=>++count===2?json({message:'Цикл'},409):new Response(null,{status:204}));
  await assert.rejects(writeDependencyChanges({removals:[],additions:[{taskId:2,dependencyId:1},{taskId:3,dependencyId:2},{taskId:4,dependencyId:3}]},0,0),/Уже сохранено изменений связей: 1/);
  assert.equal(count,2);
});
test('form and linking dialog offer optional ordering rather than enforcing a chain',()=>{
  assert.match(app,/function DependencyGroup/);assert.match(app,/Задать порядок внутри этой группы/);
  assert.ok(app.includes('const [orderedBefore, setOrderedBefore] = useState(false)'));
  assert.ok(app.includes('const [orderedAfter, setOrderedAfter] = useState(false)'));
  assert.match(app,/useState\('before'\)/);assert.match(app,/Строгая цепочка/);
  assert.match(app,/writeDependencyChanges\(dependencyPlan, anchor, saved.id\)/);
});
test('status picker sends a status-only PATCH, and blocked completion remains a server error',async t=>{
  assert.match(app,/function TaskStatusPicker/);assert.match(app,/value=\{task.status\}/);
  assert.match(app,/await api\('\/tasks\/' \+ task.id, 'PATCH', \{status: nextStatus\}\)/);
  t.mock.method(globalThis,'fetch',async(path,options)=>{assert.equal(path,'/tasks/2');assert.equal(options.method,'PATCH');assert.deepEqual(JSON.parse(options.body),{status:'completed'});return json({message:'Невыполненная зависимость'},409);});
  await assert.rejects(api('/tasks/2','PATCH',{status:'completed'}),/Невыполненная зависимость/);
});
test('task relationships are collapsed initially and use an accessible click toggle',()=>{
  assert.match(app,/function TaskLinkDisclosure/);assert.match(app,/aria-expanded=\{open\}[^\n]*onClick=\{\(\) => setOpen/);
  assert.match(app,/\{open && hasLinks && <TaskLinkSummary/);assert.doesNotMatch(app,/blocked-tooltip|function BlockedIndicator/);
  assert.match(app,/secondary task-links-toggle/);
});

// Предварительная проверка учитывает транзитивные связи и текущий выбор.
test('candidate directions reject a transitive cycle before saving',()=>{
 const rows=[task(1),task(2,[1]),task(3,[2]),task(4)];
 assert.equal(dependencyChoiceAllowed(rows,relativeEdges(1,[3],[])),false);
 assert.equal(dependencyChoiceAllowed(rows,relativeEdges(1,[],[3])),true);
 assert.equal(dependencyChoiceAllowed(rows,relativeEdges(2,[4],[4])),false);
});
test('candidate directions account for edges explicitly removed in the form',()=>{
 const rows=[task(1),task(2,[1]),task(3,[2])];
 assert.equal(dependencyChoiceAllowed(rows,relativeEdges(2,[],[1,3]),relativeRemovals(2,[1],[3],[],[1,3])),true);
 assert.equal(dependencyChoiceAllowed(rows,relativeEdges(2,[],[1,3])),false);
});
test('strict choice inserts into a valid position and refuses invalid swaps',()=>{
 const rows=[task(1),task(2,[1]),task(3,[2]),task(4)];
 const valid=ids=>{try {if(ids.length>1)planChain(ids,rows);return true;}catch{return false;}};
 assert.deepEqual(insertDependencyChoice([2,3],1,valid,true),[1,2,3]);
 assert.equal(insertDependencyChoice([2,3],1,valid,false),null);
 assert.deepEqual(orderDependencyGroup([3,1,2],valid),[1,2,3]);
 assert.equal(valid([2,1,3]),false);
});
test('compact task choices provide three rows and scrolling rather than a selection cap',()=>{
 assert.match(css,/compact-choice-list[^}]*max-height:calc\(3 \* 44px/);
 assert.match(css,/compact-choice-list[^}]*overflow-y:auto/);
 assert.match(app,/Создаст цикл/);
});
