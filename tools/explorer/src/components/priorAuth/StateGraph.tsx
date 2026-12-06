import { useId } from 'react';
import { KIND_LABEL, NODE, edgeKey, edgePath, graphSize, nodeBox, stateLabel, traversal } from '../../priorAuth/model.ts';
import type { Graph, PaState, Transition } from '../../priorAuth/types.ts';

interface Props {
  graph: Graph;
  history: Transition[];
  current: PaState;
}

/**
 * The service's state graph with this run's path drawn over it. Who acts in
 * each state is written on the node and echoed by its outline (square: rules,
 * dashed: model, pill: clinician, double: outcome); the path taken is solid,
 * the rest dashed; the current state is outlined heavily and marked "now".
 */
export function StateGraph({ graph, history, current }: Props) {
  const markerId = useId();
  const { edges: taken, states: visited } = traversal(history);
  const { width, height } = graphSize();

  return (
    <svg className="pa-graph" viewBox={`0 0 ${width} ${height}`} role="img" aria-label={`State graph; run is at ${stateLabel(current)}`}>
      <defs>
        {['taken', 'idle'].map((kind) => (
          <marker key={kind} id={`${markerId}-${kind}`} viewBox="0 0 8 8" refX="7" refY="4" markerWidth="7" markerHeight="7" orient="auto">
            <path d="M0,0 L8,4 L0,8 z" className={`pa-arrow-${kind}`} />
          </marker>
        ))}
      </defs>

      {graph.edges.map(({ from, to }) => {
        const isTaken = taken.has(edgeKey(from, to));
        return (
          <path
            key={edgeKey(from, to)}
            d={edgePath(from, to)}
            className={isTaken ? 'pa-edge taken' : 'pa-edge'}
            markerEnd={`url(#${markerId}-${isTaken ? 'taken' : 'idle'})`}
          />
        );
      })}

      {graph.nodes.map(({ state, kind }) => {
        const { x, y } = nodeBox(state);
        const isCurrent = state === current;
        const classes = ['pa-node', `kind-${kind.toLowerCase()}`, visited.has(state) ? 'visited' : '', isCurrent ? 'current' : '']
          .filter(Boolean)
          .join(' ');
        return (
          <g key={state} className={classes} transform={`translate(${x},${y})`}>
            <title>{`${stateLabel(state)} (${KIND_LABEL[kind]})${isCurrent ? ', current state' : visited.has(state) ? ', visited' : ''}`}</title>
            <rect width={NODE.width} height={NODE.height} rx={kind === 'HUMAN' ? NODE.height / 2 : 4} />
            {kind === 'TERMINAL' && <rect className="inner" x={3} y={3} width={NODE.width - 6} height={NODE.height - 6} rx={2} />}
            <text x={NODE.width / 2} y={15} className="label">
              {stateLabel(state)}
            </text>
            <text x={NODE.width / 2} y={27} className="kind">
              {isCurrent ? `now · ${KIND_LABEL[kind]}` : KIND_LABEL[kind]}
            </text>
          </g>
        );
      })}
    </svg>
  );
}
