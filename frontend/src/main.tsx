import { createRoot } from 'react-dom/client'
import App from './App'
import 'pretendard/dist/web/variable/pretendardvariable-dynamic-subset.css'
import './style.css'

const root = createRoot(document.getElementById('root')!)
if (import.meta.env.DEV && import.meta.env.MODE === 'gpu') {
  void import('./DevApp').then(({ default: DevApp }) => root.render(<DevApp />))
} else {
  root.render(<App />)
}
