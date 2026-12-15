const states = {
  OPEN: { label: '开放报名', tone: 'success', order: 1 },
  WAITLIST: { label: '满员可候补', tone: 'warning', order: 1 },
  MIXED: { label: '部分票档已满', tone: 'warning', order: 1 },
  NO_TIERS: { label: '暂无票档', tone: 'info', order: 3 },
  SCHEDULED: { label: '报名未开始', tone: 'primary', order: 2 },
  CLOSED: { label: '报名关闭', tone: 'info', order: 3 },
  IN_PROGRESS: { label: '进行中', tone: 'primary', order: 0 },
  STARTED: { label: '已开始', tone: 'info', order: 4 },
  ENDED: { label: '已结束', tone: 'info', order: 4 }
};

export function getActivityPhase(activity) {
  return activity?.phase || (activity?.status === 1 ? 'OPEN' : 'CLOSED');
}

export function getActivityState(activity) {
  const phase = getActivityPhase(activity);
  if (phase !== 'OPEN') return states[phase] || states.CLOSED;

  const tiers = activity.tierList || [];
  if (!tiers.length) return states.NO_TIERS;
  const fullCount = tiers.filter(tier => tier.capacity === 0).length;
  if (fullCount === tiers.length) return states.WAITLIST;
  return fullCount ? states.MIXED : states.OPEN;
}
