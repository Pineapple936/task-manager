import { useEffect, useRef, useState } from 'react';
import { fetchTaskList } from '../../api/client';
import { HelpTip } from '../common';
import { algorithms, milliseconds } from '../../utils/taskFields';

/** Последовательно запрашивает результаты алгоритмов с одинаковыми параметрами. */
export function AlgorithmComparison({path, params, kinds}) {
  const [rows,setRows]=useState([]), [busy,setBusy]=useState(false);
  const active=useRef(null);
  useEffect(()=>{compare();return ()=>{active.current?.abort();active.current=null;};},[]);
  // Измеряет каждый алгоритм последовательно на одинаковых параметрах.
  async function compare(){
    if(active.current)return;
    const controller=new AbortController();active.current=controller;setRows([]);setBusy(true);
    try {
      for(const kind of kinds){
        const query=new URLSearchParams(params);query.set('algorithm',kind);
        try {
          const result=await fetchTaskList(path+'?'+query,controller.signal);
          if(controller.signal.aborted)return;
          setRows(old=>[...old,{kind,time:result.executionTimeMs,count:result.tasks.length}]);
        } catch(err){if(controller.signal.aborted)return;setRows(old=>[...old,{kind,error:err.message}]);}
      }
    } finally {if(!controller.signal.aborted){active.current=null;setBusy(false);}}
  }
  return <section className="admin-comparison stack"><div className="row heading"><strong>Сравнение алгоритмов <HelpTip text="Один последовательный запуск каждого алгоритма на одинаковых параметрах. Время алгоритма возвращает сервер; результаты могут меняться между запусками."/></strong><small role="status">{busy?'Сравниваю…':'Результаты сравнения'}</small></div>{rows.length>0&&<div className="admin-comparison-scroll"><table className="admin-comparison-table"><thead><tr><th>Алгоритм</th><th>Задач</th><th>Время, мс</th></tr></thead><tbody>{rows.map(row=><tr key={row.kind}><td>{algorithms[row.kind]}</td><td>{row.count??'—'}</td><td>{row.error?<span role="alert">{row.error}</span>:Number.isFinite(row.time)?<div className="comparison-value"><strong>{milliseconds.format(row.time)}</strong><span className="comparison-track" aria-hidden="true"><span style={{width:Math.max(0,row.time)/Math.max(0.000001,...rows.map(item=>Number.isFinite(item.time)?item.time:0))*100+'%'}}/></span></div>:'Нет замера'}</td></tr>)}</tbody></table></div>}</section>;
}
