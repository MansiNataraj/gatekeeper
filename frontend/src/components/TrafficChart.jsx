// A small hand-drawn SVG line chart: allowed and blocked requests per second.
const WIDTH = 720
const HEIGHT = 200
const PAD = { top: 10, right: 12, bottom: 22, left: 36 }

export default function TrafficChart({ series }) {
  const innerW = WIDTH - PAD.left - PAD.right
  const innerH = HEIGHT - PAD.top - PAD.bottom
  const max = Math.max(5, ...series.map((p) => Math.max(p.allowed, p.blocked)))
  const niceMax = Math.ceil(max / 5) * 5

  const x = (i) => PAD.left + (i / Math.max(series.length - 1, 1)) * innerW
  const y = (v) => PAD.top + innerH - (v / niceMax) * innerH
  const line = (field) =>
    series.map((p, i) => `${i === 0 ? 'M' : 'L'}${x(i).toFixed(1)},${y(p[field]).toFixed(1)}`).join(' ')

  const ticks = [0, niceMax / 2, niceMax]

  return (
    <svg
      viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
      className="chart"
      role="img"
      aria-label="Requests per second over the last 60 seconds"
    >
      {ticks.map((t) => (
        <g key={t}>
          <line x1={PAD.left} x2={WIDTH - PAD.right} y1={y(t)} y2={y(t)} className="grid" />
          <text x={PAD.left - 6} y={y(t) + 4} textAnchor="end" className="axis">{t}</text>
        </g>
      ))}
      <text x={PAD.left} y={HEIGHT - 4} className="axis">60s ago</text>
      <text x={WIDTH - PAD.right} y={HEIGHT - 4} textAnchor="end" className="axis">now</text>
      <path d={line('allowed')} className="line allowed" />
      <path d={line('blocked')} className="line blocked" />
    </svg>
  )
}
