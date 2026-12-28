import { createTag } from './api'
import type { Tag, TagInput } from './types'

export const STARTER_TAGS: TagInput[] = [
  {
    slug: 'paycheck',
    name: 'Paycheck',
    color: 'emerald',
    icon: 'wallet',
    default_visibility: 'private',
    visibility: 'private',
    target_app: 'fiatlife',
    skill_hint: 'fiatlife-paycheck',
    expects_review: true,
    pinned: true,
    sort_order: 10,
    instructions:
      'Extract pay date, employer, gross pay, taxes/deductions, and net pay using the fiatlife-paycheck skill. Submit as a draft for review in FiatLife and return target_app="fiatlife" with the relative review path.',
  },
  {
    slug: 'warranty',
    name: 'Warranty',
    color: 'orange',
    icon: 'shield',
    default_visibility: 'household',
    visibility: 'household',
    target_app: 'cypherlog',
    skill_hint: 'cypherlog-warranty',
    expects_review: true,
    pinned: true,
    sort_order: 20,
    instructions:
      'Extract product/item, vendor, purchase date, price, serial/model number, and warranty end date using the cypherlog-warranty skill. Save as a draft in CypherLog and return target_app="cypherlog" with the relative review path.',
  },
  {
    slug: 'summarize',
    name: 'Summarize',
    color: 'teal',
    icon: 'file-text',
    default_visibility: 'private',
    visibility: 'private',
    target_app: null,
    skill_hint: null,
    expects_review: false,
    pinned: true,
    sort_order: 30,
    instructions:
      'Read the attached files or note carefully and leave a clean, structured Markdown summary (key takeaways, dates, numbers, and action items) on the From Agents shelf.',
  },
]

export async function seedStarterTags(
  household: string,
  existingTags: Tag[],
): Promise<Tag[]> {
  const existingSlugs = new Set(existingTags.map((t) => t.slug.toLowerCase()))
  const created: Tag[] = []
  for (const spec of STARTER_TAGS) {
    if (existingSlugs.has(spec.slug.toLowerCase())) continue
    const tag = await createTag(household, spec)
    created.push(tag)
  }
  return created
}
